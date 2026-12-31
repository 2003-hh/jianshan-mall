package com.teachdemo.trade.aftersale;

import com.teachdemo.trade.aftersale.AfterSaleRows.Request;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.payment.PaymentRepository;
import com.teachdemo.trade.payment.PaymentRow;
import com.teachdemo.trade.refund.RefundExecution;
import com.teachdemo.trade.shared.Money;
import com.teachdemo.trade.shared.TradeException;
import com.teachdemo.trade.shipment.ShipmentService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class AfterSaleService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.teachdemo.trade.support.WorkflowRepository workflows;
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
    private final RefundExecution refunds;
    private final AfterSaleRepository cases;

    AfterSaleService(OrderRepository orders, PaymentRepository payments, RefundExecution refunds,
                  AfterSaleRepository cases) {
        this.orders = orders;
        this.payments = payments;
        this.refunds = refunds;
        this.cases = cases;
    }

    public record Quote(String product,String amount,String label,LocalDateTime deadline,long payment,String existing) {}

    // 草稿只保存商城核定的快照。确认时在同一订单锁内再次报价并提交。
    @Transactional(isolation=Isolation.READ_COMMITTED,noRollbackFor=TradeException.class)
    public Quote quote(String user,String orderNo,AfterSaleData.Apply input) {
        var order=lockOrder(orderNo);
        if (!user.equals(order.userId())) throw orderMissing();
        var active=cases.active(orderNo);
        if (active!=null) return new Quote(null,null,null,null,0,active.requestId());
        var data=application(input);
        var now=cases.now();
        if (AfterSalePolicy.expired(order,now)) throw stateConflict();
        var reason=AfterSalePolicy.options(order,now).stream().filter(o->o.type().equals(data.type()))
            .flatMap(o->o.reasons().stream()).filter(r->r.code().equals(data.reasonCode()))
            .findFirst().orElseThrow(AfterSaleService::stateConflict);
        if (reason.requiresNote() && data.note().isEmpty()) throw stateConflict();
        var paid=payment(order,data.type());
        var items=orders.items(order.id());
        if (items.isEmpty()) throw stateConflict();
        String product=items.get(0).name()+(items.size()>1 ? " 等"+items.size()+"种商品（整单）":"");
        return new Quote(product,Money.format(paid.amount()),reason.label(),order.afterSaleDeadlineAt(),paid.id(),null);
    }

    // 锁订单并校验归属、期限与实付金额，再创建待审核售后单。重复提交先找原申请。
    public AfterSaleData.View apply(String user, String orderNo, String key, AfterSaleData.Apply input) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,64}")) throw TradeException.invalid("Idempotency-Key 格式无效");
        var order = lockOrder(orderNo);
        if (!user.equals(order.userId())) throw orderMissing();
        Application inputData = application(input);
        // 买家重试时先找回原申请；售后截止时间只限制新申请。
        var existing = cases.requestByKey(user, key);
        if (existing != null) return replay(existing, orderNo, inputData);
        var active = cases.active(orderNo);
        if (active != null) return view(active, false);
        LocalDateTime now = cases.now();
        if (AfterSalePolicy.expired(order, now)) {
            throw new TradeException(HttpStatus.CONFLICT, "AFTER_SALE_EXPIRED", "订单已超过售后申请期限");
        }
        var option = AfterSalePolicy.options(order, now).stream()
            .filter(candidate -> candidate.type().equals(inputData.type())).findFirst().orElseThrow(AfterSaleService::stateConflict);
        var reason = option.reasons().stream().filter(item -> item.code().equals(inputData.reasonCode())).findFirst()
            .orElseThrow(() -> TradeException.invalid("退款原因不适用当前售后类型"));
        if (reason.requiresNote() && inputData.note().isEmpty()) throw TradeException.invalid("选择其他原因时必须说明");
        var payment = payment(order, inputData.type());

        String requestId = "AS-" + UUID.randomUUID().toString().replace("-", "");
        try {
            cases.apply(requestId, orderNo, user, payment.amount(),
                inputData.legacy() ? inputData.note() : reason.label(), key, inputData.type(), inputData.reasonCode(),
                nullable(inputData.note()), order.afterSaleDeadlineAt());
        } catch (DuplicateKeyException ex) {
            existing = cases.requestByKey(user, key);
            if (existing == null) throw ex;
            return replay(existing, orderNo, inputData);
        }
        return view(cases.request(requestId), false);
    }

    @Transactional(readOnly = true)
    // 给申请页返回当前可选类型、原因和截止时间；提交时会重新校验。
    public AfterSaleData.Options options(String user, String orderNo) {
        var order = orders.byNumber(orderNo);
        if (order == null || !user.equals(order.userId())) throw orderMissing();
        return new AfterSaleData.Options(instant(order.afterSaleDeadlineAt(), ZoneOffset.UTC),
            AfterSalePolicy.options(order, cases.now()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AfterSaleData.Page list(String user, String status, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || (status != null && !FILTERS.contains(status))) {
            throw TradeException.invalid("售后状态或分页参数无效");
        }
        return new AfterSaleData.Page(cases.list(user, status, (page - 1L) * size, size).stream()
            .map(row -> view(row, user == null)).toList(), cases.count(user, status), page, size);
    }

    @Transactional(readOnly = true)
    public AfterSaleData.View detail(String user, String id) { return view(request(user, id), user == null); }

    // 按审核结果推进申请。仅退款可直接排入资金任务，退货或拦截先等待退件。
    public AfterSaleData.View review(String reviewer, String id, AfterSaleData.Review input) {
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
        AfterSaleData.ReturnAddress address = null;
        // 同意未发货退款即可创建退款任务；已发货的订单先等拦截退回或买家寄回。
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
        if (cases.review(sale.id(), reviewer, status, nullable(note), sale.status(), decision, address) != 1) {
            throw stateConflict();
        }
        if (PROCESSING.equals(status)) refunds.enqueue(sale.id(), payment.id(), sale.amount());
        workflows.transition(sale.id(),approval ? "REVIEW_APPROVED" : INFO.equals(status) ? "INFO_REQUESTED":"REVIEW_REJECTED",status,nullable(note));
        return view(request(null, id), true);
    }

    // 买家补充说明后，原申请回到待审核。
    public AfterSaleData.View supplement(String user, String id, AfterSaleData.Supplement input) {
        String note = required(input.note(), 1000, "请输入补充说明");
        lockOrder(request(user, id).orderNo());
        var sale = request(user, id);
        if (REVIEW.equals(sale.status()) && note.equals(sale.supplementNote())) return view(sale, false);
        if (cases.supplement(sale.id(), note) != 1) throw stateConflict();
        workflows.transition(sale.id(),"INFO_SUPPLEMENTED",REVIEW,null);
        return view(request(user, id), false);
    }

    // 登记买家寄回的承运商与运单号，将申请推进到退件在途。
    public AfterSaleData.View returnShipment(String user, String id, AfterSaleData.ReturnShipment input) {
        String carrier = required(input.carrier(), 64, "请输入有效承运商");
        String tracking = required(input.trackingNo(), 64, "请输入有效退货运单号");
        if (!tracking.matches("[A-Za-z0-9-]+")) throw TradeException.invalid("退货运单号格式无效");
        lockOrder(request(user, id).orderNo());
        var sale = request(user, id);
        if (carrier.equals(sale.returnCarrier()) && tracking.equals(sale.returnTrackingNo())) return view(sale, false);
        if (cases.returnShipment(sale.id(), carrier, tracking) != 1) throw stateConflict();
        workflows.transition(sale.id(),"RETURN_SHIPPED",RETURN_TRANSIT,null);
        return view(request(user, id), false);
    }

    // 确认已收到退件，记录是否恢复可售库存，并在同一事务中创建退款任务。
    public AfterSaleData.View confirmReturn(String reviewer, String id, AfterSaleData.ConfirmReturn input) {
        String note = clean(input.note());
        if (input.restock() == null || note.length() > 255) throw TradeException.invalid("请选择退件是否可售");
        var order = lockOrder(request(null, id).orderNo());
        var sale = request(null, id);
        if (sale.returnReceivedAt() != null && Objects.equals(sale.restock(), input.restock())) return view(sale, true);
        if (!canConfirmReturn(sale)) throw stateConflict();
        var payment = payment(order, type(sale));
        if (payment.amount().compareTo(sale.amount()) != 0) throw stateConflict();
        // 商家验收后才创建资金任务。退件能否重新入库由本次验收单独记录。
        if (cases.confirmReturn(sale.id(), reviewer, sale.status(), input.restock(), nullable(note)) != 1) throw stateConflict();
        refunds.enqueue(sale.id(), payment.id(), sale.amount());
        workflows.transition(sale.id(),"RETURN_RECEIVED",PROCESSING,null);
        return view(request(null, id), true);
    }

    // 恢复待核对任务，后台沿用原退款号查款。
    public AfterSaleData.View recheck(String id) {
        lockOrder(request(null, id).orderNo());
        var sale = request(null, id);
        if (PROCESSING.equals(sale.status())) return view(sale, true);
        if (!MANUAL.equals(sale.status())) throw stateConflict();
        refunds.requestRecheck(sale.id());
        return view(request(null, id), true);
    }

    // 从订单对应的成功支付流水核对可退金额。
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
        var row = cases.request(id);
        if (row == null || (user != null && !user.equals(row.userId()))) {
            throw new TradeException(HttpStatus.NOT_FOUND, "AFTER_SALE_NOT_FOUND", "售后申请不存在");
        }
        return row;
    }

    private AfterSaleData.View replay(Request existing, String orderNo, Application data) {
        boolean sameReason = existing.reasonCode() == null ? data.legacy() && data.note().equals(existing.reason())
            : data.reasonCode().equals(existing.reasonCode()) && data.note().equals(clean(existing.buyerNote()));
        if (!orderNo.equals(existing.orderNo()) || !data.type().equals(type(existing)) || !sameReason) {
            throw new TradeException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "该幂等键已用于另一份申请");
        }
        return view(existing, false);
    }

    private AfterSaleData.View view(Request row, boolean admin) {
        var reviews = admin ? reviews(row) : List.<String>of();
        var actions = new java.util.ArrayList<String>();
        if (admin && canConfirmReturn(row)) actions.add("CONFIRM_RETURN");
        if (admin && MANUAL.equals(row.status())) actions.add("RECHECK");
        if (!admin && INFO.equals(row.status())) actions.add("SUPPLEMENT");
        if (!admin && WAIT_RETURN.equals(row.status())) actions.add("SUBMIT_RETURN");
        var link = admin ? workflows.linked(row.requestId()) : null;
        return new AfterSaleData.View(row.requestId(), row.orderNo(), row.requestType(), row.status(),
            row.amount() == null ? null : Money.format(row.amount()), row.reason(), row.note(),
            instant(row.createdAt(), row.createdByMall() ? ZoneOffset.UTC : LEGACY_ZONE),
            instant(row.reviewedAt(), ZoneOffset.UTC), instant(row.refundedAt(), ZoneOffset.UTC), row.refundNo(),
            row.stockReleaseStatus(), !reviews.isEmpty(), admin && MANUAL.equals(row.status()),
            row.createdByMall() ? type(row) : null, row.reasonCode(), row.buyerNote(), row.supplementNote(),
            instant(row.requestedDeadlineAt(), ZoneOffset.UTC),
            row.returnAddress() == null ? null : new AfterSaleData.ReturnAddress(row.returnName(), row.returnPhone(), row.returnAddress()),
            row.returnCarrier(), row.returnTrackingNo(), instant(row.returnReceivedAt(), ZoneOffset.UTC), row.returnNote(),
            row.restock(), actions, reviews, reasonsByAction(row, reviews),
            admin ? (link==null ? "MANUAL":"AI_SUPPORT") : null,
            link==null ? null:link.conversation(),link==null ? null:link.workflow());
    }

    private static java.util.Map<String,List<AfterSaleData.Reason>> reasonsByAction(Request row, List<String> actions) {
        var options = new LinkedHashMap<String,List<AfterSaleData.Reason>>();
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

    private static List<AfterSaleData.Reason> reviewReasons(Request sale, String decision) {
        return switch (decision) {
            case "APPROVE" -> List.of(new AfterSaleData.Reason("AGREE", "同意申请", false));
            case "REQUEST_INFO" -> AfterSalePolicy.REFUND_ONLY.equals(type(sale))
                ? List.of(new AfterSaleData.Reason("NEED_DETAILS", "请补充问题说明", true))
                : List.of(new AfterSaleData.Reason("NEED_DETAILS", "请补充问题说明", true),
                    new AfterSaleData.Reason("NEED_DELIVERY_INFO", "请补充物流或签收情况", true));
            case "REJECT" -> switch (sale.status()) {
                case WAIT_INTERCEPT -> List.of(new AfterSaleData.Reason("NO_RETURN_CONFIRMED", "未核实包裹退回", true));
                case WAIT_RETURN, RETURN_TRANSIT -> List.of(new AfterSaleData.Reason("RETURN_MISMATCH", "退件不符合申请", true));
                default -> List.of(new AfterSaleData.Reason("NOT_ELIGIBLE", "不满足申请条件", true));
            };
            default -> List.of();
        };
    }

    private static String type(Request row) {
        return row.saleType() == null ? AfterSalePolicy.REFUND_ONLY : row.saleType();
    }

    private static AfterSaleData.ReturnAddress returnAddress(AfterSaleData.ReturnAddress address) {
        if (address == null) throw TradeException.invalid("必须提供退货地址");
        return new AfterSaleData.ReturnAddress(required(address.name(), 64, "退货收件人无效"),
            required(address.phone(), 32, "退货联系电话无效"), required(address.address(), 255, "退货地址无效"));
    }

    private static Application application(AfterSaleData.Apply input) {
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
