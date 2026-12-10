package com.teachdemo.trade.service;

import com.teachdemo.trade.client.AlipaySandboxClient.RefundResult;
import com.teachdemo.trade.dto.RefundData;
import com.teachdemo.trade.dto.OrderData.StockLine;
import com.teachdemo.trade.entity.OrderRow;
import com.teachdemo.trade.entity.RefundRows.Request;
import com.teachdemo.trade.entity.RefundRows.Task;
import com.teachdemo.trade.entity.PaymentRow;
import com.teachdemo.trade.repository.OrderRepository;
import com.teachdemo.trade.repository.PaymentRepository;
import com.teachdemo.trade.repository.RefundRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class RefundService {
    private static final String REVIEW = "PENDING_REVIEW";
    private static final String PROCESSING = "REFUNDING";
    private static final String REFUNDED = "REFUNDED";
    private static final String MANUAL = "NEEDS_REVIEW";
    private static final String REJECTED = "REJECTED";
    private static final String INFO = "NEEDS_INFO";
    private static final String WAIT_RETURN = "WAITING_RETURN";
    private static final String RETURN_TRANSIT = "RETURN_IN_TRANSIT";
    private static final String WAIT_INTERCEPT = "WAITING_INTERCEPT";
    private static final Set<String> FILTERS = Set.of(REVIEW, PROCESSING, REFUNDED, MANUAL, REJECTED,
        INFO, WAIT_RETURN, RETURN_TRANSIT, WAIT_INTERCEPT);
    private static final ZoneId LEGACY_ZONE = ZoneId.of("Asia/Shanghai");
    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final int attempts;

    RefundService(OrderRepository orders, PaymentRepository payments, RefundRepository refunds,
                  @Value("${trade.refund.max-attempts:8}") int attempts) {
        if (attempts < 2) throw new IllegalArgumentException("Invalid refund attempt limit");
        this.orders = orders;
        this.payments = payments;
        this.refunds = refunds;
        this.attempts = attempts;
    }

    public RefundData.View apply(String user, String orderNo, String key, RefundData.Apply input) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,64}")) throw TradeException.invalid("Idempotency-Key 格式无效");
        var order = lockOrder(orderNo);
        if (!user.equals(order.userId())) throw orderMissing();
        Application inputData = application(input);
        var existing = refunds.requestByKey(user, key);
        if (existing != null) return replay(existing, orderNo, inputData);
        var active = refunds.active(orderNo);
        if (active != null) return view(active, false);
        LocalDateTime now = refunds.now();
        if (AfterSalePolicy.expired(order, now)) {
            throw new TradeException(HttpStatus.CONFLICT, "AFTER_SALE_EXPIRED", "订单已超过售后申请期限");
        }
        var option = AfterSalePolicy.options(order, now).stream()
            .filter(candidate -> candidate.type().equals(inputData.type())).findFirst().orElseThrow(RefundService::stateConflict);
        var reason = option.reasons().stream().filter(item -> item.code().equals(inputData.reasonCode())).findFirst()
            .orElseThrow(() -> TradeException.invalid("退款原因不适用当前售后类型"));
        if (reason.requiresNote() && inputData.note().isEmpty()) throw TradeException.invalid("选择其他原因时必须说明");
        var payment = payment(order, inputData.type());

        String requestId = "AS-" + UUID.randomUUID().toString().replace("-", "");
        try {
            refunds.apply(requestId, orderNo, user, payment.amount(),
                inputData.legacy() ? inputData.note() : reason.label(), key, inputData.type(), inputData.reasonCode(),
                nullable(inputData.note()), order.afterSaleDeadlineAt());
        } catch (DuplicateKeyException ex) {
            existing = refunds.requestByKey(user, key);
            if (existing == null) throw ex;
            return replay(existing, orderNo, inputData);
        }
        return view(refunds.request(requestId), false);
    }

    @Transactional(readOnly = true)
    public RefundData.Options options(String user, String orderNo) {
        var order = orders.byNumber(orderNo);
        if (order == null || !user.equals(order.userId())) throw orderMissing();
        return new RefundData.Options(instant(order.afterSaleDeadlineAt(), ZoneOffset.UTC),
            AfterSalePolicy.options(order, refunds.now()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RefundData.Page list(String user, String status, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || (status != null && !FILTERS.contains(status))) {
            throw TradeException.invalid("售后状态或分页参数无效");
        }
        return new RefundData.Page(refunds.list(user, status, (page - 1L) * size, size).stream()
            .map(row -> view(row, user == null)).toList(), refunds.count(user, status), page, size);
    }

    @Transactional(readOnly = true)
    public RefundData.View detail(String user, String id) { return view(request(user, id), user == null); }

    public RefundData.View review(String reviewer, String id, RefundData.Review input) {
        String decision = clean(input.decision());
        boolean approval = "APPROVE".equals(decision);
        String note = clean(input.note());
        if (!Set.of("APPROVE", "REJECT", "REQUEST_INFO").contains(decision) || (!approval && note.isEmpty())
            || note.length() > 255) {
            throw TradeException.invalid("审核决定或说明无效，驳回和请补充必须填写说明");
        }
        var order = lockOrder(request(null, id).orderNo());
        var sale = request(null, id);
        if (!sale.createdByMall()) throw stateConflict();
        if (!reviews(sale).contains(decision)) {
            if (decision.equals(sale.reviewAction()) || (sale.reviewAction() == null
                && ((approval && sale.refundNo() != null) || ("REJECT".equals(decision) && REJECTED.equals(sale.status()))))) {
                return view(sale, true);
            }
            throw new TradeException(HttpStatus.CONFLICT, "REFUND_ALREADY_REVIEWED", "申请已作出不同的审核决定");
        }
        String type = type(sale);
        String status;
        RefundData.ReturnAddress address = null;
        if (approval) {
            status = switch (type) {
                case AfterSalePolicy.REFUND_ONLY -> PROCESSING;
                case AfterSalePolicy.INTERCEPT_REFUND -> WAIT_INTERCEPT;
                case AfterSalePolicy.RETURN_REFUND -> WAIT_RETURN;
                default -> throw stateConflict();
            };
            if (WAIT_RETURN.equals(status)) address = returnAddress(input.returnAddress());
        } else {
            status = "REJECT".equals(decision) ? REJECTED : INFO;
        }
        checkReviewReason(sale, decision, input.reasonCode());
        var payment = payment(order, type);
        if (payment.amount().compareTo(sale.amount()) != 0) throw stateConflict();
        if (refunds.review(sale.id(), reviewer, status, nullable(note), sale.status(), decision, address) != 1) {
            throw stateConflict();
        }
        if (PROCESSING.equals(status)) createTask(sale, payment);
        return view(request(null, id), true);
    }

    public RefundData.View supplement(String user, String id, RefundData.Supplement input) {
        String note = required(input.note(), 1000, "请输入补充说明");
        lockOrder(request(user, id).orderNo());
        var sale = request(user, id);
        if (REVIEW.equals(sale.status()) && note.equals(sale.supplementNote())) return view(sale, false);
        if (refunds.supplement(sale.id(), note) != 1) throw stateConflict();
        return view(request(user, id), false);
    }

    public RefundData.View returnShipment(String user, String id, RefundData.ReturnShipment input) {
        String carrier = required(input.carrier(), 64, "请输入有效承运商");
        String tracking = required(input.trackingNo(), 64, "请输入有效退货运单号");
        if (!tracking.matches("[A-Za-z0-9-]+")) throw TradeException.invalid("退货运单号格式无效");
        lockOrder(request(user, id).orderNo());
        var sale = request(user, id);
        if (carrier.equals(sale.returnCarrier()) && tracking.equals(sale.returnTrackingNo())) return view(sale, false);
        if (refunds.returnShipment(sale.id(), carrier, tracking) != 1) throw stateConflict();
        return view(request(user, id), false);
    }

    public RefundData.View confirmReturn(String reviewer, String id, RefundData.ConfirmReturn input) {
        String note = clean(input.note());
        if (input.restock() == null || note.length() > 255) throw TradeException.invalid("请选择退件是否可售");
        var order = lockOrder(request(null, id).orderNo());
        var sale = request(null, id);
        if (sale.returnReceivedAt() != null && Objects.equals(sale.restock(), input.restock())) return view(sale, true);
        if (!canConfirmReturn(sale)) throw stateConflict();
        var payment = payment(order, type(sale));
        if (payment.amount().compareTo(sale.amount()) != 0) throw stateConflict();
        if (refunds.confirmReturn(sale.id(), reviewer, sale.status(), input.restock(), nullable(note)) != 1) throw stateConflict();
        createTask(sale, payment);
        return view(request(null, id), true);
    }

    private void createTask(Request sale, PaymentRow payment) {
        refunds.createTask(sale.id(), payment.id(), "JMR-" + UUID.randomUUID().toString().replace("-", ""), sale.amount());
    }

    public RefundData.View recheck(String id) {
        lockOrder(request(null, id).orderNo());
        var sale = request(null, id);
        if (PROCESSING.equals(sale.status())) return view(sale, true);
        if (!MANUAL.equals(sale.status()) || refunds.recheck(sale.id()) != 1) throw stateConflict();
        if (refunds.saleStatus(sale.id(), MANUAL, PROCESSING) != 1) throw stateConflict();
        return view(request(null, id), true);
    }

    public boolean claim(Task task) {
        return refunds.claim(task) == 1;
    }

    public void refundResult(Task task, RefundResult result) {
        var order = lockOrder(task.orderNo());
        if (!ownsClaim(task, "QUERY")) return;
        if (result.succeeded()) {
            if (refunds.completeOrder(order.id(), task.saleId()) != 1
                || refunds.saleStatus(task.saleId(), PROCESSING, REFUNDED) != 1) throw stateConflict();
            refunds.success(task.id(), result.channelRef(), result.time(), task.releaseStock());
            return;
        }

        if (task.attempt() + 1 >= attempts && !"SUBMIT".equals(task.action())) {
            refunds.defer(task.id(), MANUAL, "NONE", result.error(), 0);
            if (refunds.saleStatus(task.saleId(), PROCESSING, MANUAL) != 1) throw stateConflict();
        } else {
            String action = result.retrySubmit() ? "SUBMIT" : "QUERY";
            refunds.defer(task.id(), PROCESSING, action, result.error(), delay(task.attempt()));
        }
    }

    @Transactional(readOnly = true)
    public List<StockLine> stockLines(String orderNo) {
        var order = orders.byNumber(orderNo);
        if (order == null || !REFUNDED.equals(order.status())) return List.of();
        return orders.items(order.id()).stream().map(line -> new StockLine(line.productId(), line.quantity(), line.unitPrice()))
            .toList();
    }

    public void releaseResult(Task task, boolean released) {
        lockOrder(task.orderNo());
        if (!ownsClaim(task, "RELEASE")) return;
        if (released) refunds.stockReleased(task.id());
        else refunds.defer(task.id(), "SUCCEEDED", "RELEASE", "STOCK_RELEASE_PENDING", delay(task.attempt()));
    }

    private boolean ownsClaim(Task task, String action) {
        var current = refunds.task(task.id());
        return current != null && current.attempt() == task.attempt() + 1 && action.equals(current.action());
    }

    private static int delay(int attempt) {
        return Math.min(120, 10 * (attempt + 1));
    }

    private PaymentRow payment(OrderRow order, String type) {
        boolean matchingPhase = AfterSalePolicy.REFUND_ONLY.equals(type) ? ShipmentService.shippable(order)
            : order.source() != null && order.shipmentStage() != null && Set.of("SHIPPED", "COMPLETED").contains(order.status())
                && "PAID".equals(order.paymentStatus());
        if (!matchingPhase) throw stateConflict();
        var payment = payments.latest(order.id());
        if (payment == null || !"SUCCEEDED".equals(payment.status()) || !"CNY".equals(payment.currency())
            || payment.channelTradeNo() == null || payment.channelTradeNo().isBlank()
            || payment.amount().signum() <= 0 || order.totalAmount() == null
            || payment.amount().compareTo(order.totalAmount()) != 0) throw stateConflict();
        return payment;
    }

    private OrderRow lockOrder(String orderNo) {
        var order = orders.lockByNumber(orderNo);
        if (order == null) throw orderMissing();
        return order;
    }

    private Request request(String user, String id) {
        var row = refunds.request(id);
        if (row == null || (user != null && !user.equals(row.userId()))) {
            throw new TradeException(HttpStatus.NOT_FOUND, "AFTER_SALE_NOT_FOUND", "售后申请不存在");
        }
        return row;
    }

    private static RefundData.View replay(Request existing, String orderNo, Application data) {
        boolean sameReason = existing.reasonCode() == null ? data.legacy() && data.note().equals(existing.reason())
            : data.reasonCode().equals(existing.reasonCode()) && data.note().equals(clean(existing.buyerNote()));
        if (!orderNo.equals(existing.orderNo()) || !data.type().equals(type(existing)) || !sameReason) {
            throw new TradeException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "该幂等键已用于另一份申请");
        }
        return view(existing, false);
    }

    private static RefundData.View view(Request row, boolean admin) {
        var reviews = admin ? reviews(row) : List.<String>of();
        var actions = new java.util.ArrayList<String>();
        if (admin && canConfirmReturn(row)) actions.add("CONFIRM_RETURN");
        if (admin && MANUAL.equals(row.status())) actions.add("RECHECK");
        if (!admin && INFO.equals(row.status())) actions.add("SUPPLEMENT");
        if (!admin && WAIT_RETURN.equals(row.status())) actions.add("SUBMIT_RETURN");
        return new RefundData.View(row.requestId(), row.orderNo(), row.requestType(), row.status(),
            row.amount() == null ? null : CartPricing.money(row.amount()), row.reason(), row.note(),
            instant(row.createdAt(), row.createdByMall() ? ZoneOffset.UTC : LEGACY_ZONE),
            instant(row.reviewedAt(), ZoneOffset.UTC), instant(row.refundedAt(), ZoneOffset.UTC), row.refundNo(),
            row.stockReleaseStatus(), !reviews.isEmpty(), admin && MANUAL.equals(row.status()),
            row.createdByMall() ? type(row) : null, row.reasonCode(), row.buyerNote(), row.supplementNote(),
            instant(row.requestedDeadlineAt(), ZoneOffset.UTC),
            row.returnAddress() == null ? null : new RefundData.ReturnAddress(row.returnName(), row.returnPhone(), row.returnAddress()),
            row.returnCarrier(), row.returnTrackingNo(), instant(row.returnReceivedAt(), ZoneOffset.UTC), row.returnNote(),
            row.restock(), actions, reviews, reasonsByAction(row, reviews));
    }

    private static java.util.Map<String,List<RefundData.Reason>> reasonsByAction(Request row, List<String> actions) {
        var options = new LinkedHashMap<String,List<RefundData.Reason>>();
        actions.forEach(action -> options.put(action, reviewReasons(row, action)));
        return options;
    }

    private static List<String> reviews(Request row) {
        if (!row.createdByMall()) return List.of();
        return switch (row.status()) {
            case REVIEW -> List.of("APPROVE", "REQUEST_INFO", "REJECT");
            case INFO, WAIT_RETURN, RETURN_TRANSIT, WAIT_INTERCEPT -> List.of("REJECT");
            default -> List.of();
        };
    }

    private static boolean canConfirmReturn(Request row) {
        return row.createdByMall() && (RETURN_TRANSIT.equals(row.status()) || WAIT_INTERCEPT.equals(row.status()));
    }

    private static void checkReviewReason(Request sale, String decision, String code) {
        if (code != null && !reviewReasons(sale, decision).stream().anyMatch(reason -> reason.code().equals(code))) {
            throw TradeException.invalid("审核快捷原因不适用当前动作或阶段");
        }
    }

    private static List<RefundData.Reason> reviewReasons(Request sale, String decision) {
        return switch (decision) {
            case "APPROVE" -> List.of(new RefundData.Reason("AGREE", "同意申请", false));
            case "REQUEST_INFO" -> AfterSalePolicy.REFUND_ONLY.equals(type(sale))
                ? List.of(new RefundData.Reason("NEED_DETAILS", "请补充问题说明", true))
                : List.of(new RefundData.Reason("NEED_DETAILS", "请补充问题说明", true),
                    new RefundData.Reason("NEED_DELIVERY_INFO", "请补充物流或签收情况", true));
            case "REJECT" -> switch (sale.status()) {
                case WAIT_INTERCEPT -> List.of(new RefundData.Reason("NO_RETURN_CONFIRMED", "未核实包裹退回", true));
                case WAIT_RETURN, RETURN_TRANSIT -> List.of(new RefundData.Reason("RETURN_MISMATCH", "退件不符合申请", true));
                default -> List.of(new RefundData.Reason("NOT_ELIGIBLE", "不满足申请条件", true));
            };
            default -> List.of();
        };
    }

    private static String type(Request row) {
        return row.saleType() == null ? AfterSalePolicy.REFUND_ONLY : row.saleType();
    }

    private static RefundData.ReturnAddress returnAddress(RefundData.ReturnAddress address) {
        if (address == null) throw TradeException.invalid("必须提供退货地址");
        return new RefundData.ReturnAddress(required(address.name(), 64, "退货收件人无效"),
            required(address.phone(), 32, "退货联系电话无效"), required(address.address(), 255, "退货地址无效"));
    }

    private static Application application(RefundData.Apply input) {
        boolean legacy = input.type() == null && input.reasonCode() == null && input.reason() != null;
        if (legacy) return new Application(AfterSalePolicy.REFUND_ONLY, "OTHER",
            required(input.reason(), 255, "退款原因必须为 1 至 255 字符"), true);
        String note = clean(input.note());
        if (input.type() == null || input.reasonCode() == null || note.length() > 1000) {
            throw TradeException.invalid("请选择售后类型和申请原因，说明不能超过 1000 字符");
        }
        return new Application(input.type(), input.reasonCode(), note, false);
    }

    private record Application(String type, String reasonCode, String note, boolean legacy) {}

    private static String required(String text, int max, String message) {
        String value = clean(text);
        if (value.isEmpty() || value.length() > max) throw TradeException.invalid(message);
        return value;
    }

    private static String nullable(String value) { return value.isEmpty() ? null : value; }

    private static Instant instant(LocalDateTime time, ZoneId zone) {
        return time == null ? null : time.atZone(zone).toInstant();
    }

    private static String clean(String text) { return text == null ? "" : text.strip(); }

    private static TradeException stateConflict() {
        return new TradeException(HttpStatus.CONFLICT, "REFUND_STATE_CONFLICT", "订单或退款申请当前不可执行此操作");
    }

    private static TradeException orderMissing() {
        return new TradeException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
    }
}
