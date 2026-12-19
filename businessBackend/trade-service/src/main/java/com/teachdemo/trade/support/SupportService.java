package com.teachdemo.trade.support;

import com.teachdemo.trade.order.OrderService;
import com.teachdemo.trade.shared.Money;
import com.teachdemo.trade.shared.TradeException;
import com.teachdemo.trade.support.SupportRows.Conversation;
import com.teachdemo.trade.support.SupportRows.Invitation;
import com.teachdemo.trade.support.SupportRows.Message;
import com.teachdemo.trade.support.SupportRows.Seat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class SupportService {
    public record Notice(String buyerId, String seatId, boolean queue, SupportData.Event event) {}
    private final SupportRepository repo;
    private final ApplicationEventPublisher events;
    private final int capacity;
    private final int grace;
    private final int inviteSeconds;

    SupportService(SupportRepository repo, ApplicationEventPublisher events,
                   @Value("${trade.support.capacity:1}") int capacity,
                   @Value("${trade.support.offline-grace-seconds:120}") int grace,
                   @Value("${trade.support.invitation-seconds:120}") int inviteSeconds) {
        if (capacity < 1 || capacity > 20 || grace < 1 || inviteSeconds < 1) {
            throw new IllegalArgumentException("Invalid support settings");
        }
        this.repo = repo;
        this.events = events;
        this.capacity = capacity;
        this.grace = grace;
        this.inviteSeconds = inviteSeconds;
    }

    public SupportData.Conversation open(String buyer) {
        repo.lockQueue();
        var row = repo.buyerConversation(buyer);
        if (row == null) {
            repo.open(buyer);
            row = repo.buyerConversation(buyer);
        }
        return view(row, buyer, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SupportData.Conversation detail(String user, boolean admin, long id) {
        return view(access(user, admin, id, false), user, admin);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SupportData.Messages messages(String user, boolean admin, long id, Long after, Long before, int size) {
        if (size < 1 || size > 30 || (after != null && (after < 0 || before != null)) || (before != null && before < 1)) {
            throw TradeException.invalid("消息游标或每页数量无效");
        }
        var row = access(user, admin, id, false);
        var result = repo.messages(id, after, before, size + 1);
        boolean more = result.size() > size;
        var items = new ArrayList<>(result.subList(0, Math.min(size, result.size())));
        if (after == null) Collections.reverse(items);
        return new SupportData.Messages(items.stream().map(msg -> message(row, msg)).toList(), more);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED,noRollbackFor=TradeException.class)
    public SupportData.Message send(String user, boolean admin, long id, SupportData.Send input) {
        String key = input.clientMessageId();
        String text = input.body() == null ? "" : input.body().strip();
        String order = cardNumber(input.orderNo());
        String sale = cardNumber(input.afterSaleRequestId());
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,64}") || text.length() > 2000
            || (text.isEmpty() && order == null && sale == null)) throw TradeException.invalid("消息内容或编号无效");

        repo.lockQueue();
        var row = access(user, admin, id, true);
        if (order != null && repo.orderCard(row.buyerId(), order) == null) throw missing("ORDER_NOT_FOUND");
        if (sale != null) {
            var card = repo.saleCard(row.buyerId(), sale);
            if (card == null) throw missing("AFTER_SALE_NOT_FOUND");
            if (order != null && !order.equals(card.orderNo())) throw TradeException.invalid("订单与售后卡片不匹配");
        }
        var old = repo.duplicate(id, user, key);
        if (old != null) {
            if (!old.body().equals(text) || !Objects.equals(old.orderNo(), order)
                || !Objects.equals(old.afterSaleRequestId(), sale)) {
                throw conflict("MESSAGE_ID_CONFLICT", "此消息编号已使用");
            }
            return message(row, old);
        }
        if (expire(row,offline(row))) {
            row=repo.conversation(id);
            queueChanged();
            if (admin) {
                match();
                throw conflict("SUPPORT_OWNER_CHANGED","本轮接待已结束，请刷新");
            }
        }
        boolean enqueue = !admin && ("ENDED".equals(row.status()) || "LEFT_MESSAGE".equals(row.status()));
        if (enqueue) {
            enqueue(row, "ENDED".equals(row.status()));
            row = repo.conversation(id);
            repo.event(row, null, null, "QUEUED", null, null, null);
        }
        add(row, user, admin ? "SEAT" : "BUYER", key, text, order, sale);
        if (enqueue) {
            match();
            queueChanged();
        }
        return message(row, repo.duplicate(id, user, key));
    }

    public SupportData.Conversation read(String user, boolean admin, long id, Long seq) {
        var row = access(user, admin, id, true);
        if (seq == null || seq < 0 || seq > row.lastSeq()) throw TradeException.invalid("已读序号超出本会话范围");
        if (admin) repo.readSeat(id, user, seq);
        else repo.readBuyer(id, seq);
        return view(repo.conversation(id), user, admin);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SupportData.QueueStatus queueStatus(String buyer, long id) {
        var row = access(buyer, false, id, false);
        var stats = repo.stats();
        Long ahead = "WAITING".equals(row.status()) ? repo.ahead(row) : null;
        return new SupportData.QueueStatus(row.status(), ahead == null ? null : ahead + 1, ahead, ownerName(row),
            stats.waitingCount(), stats.onlineSeatCount(), stats.servingSeatCount(), stats.occupiedSlots(),
            Instant.now(), "SERVING".equals(row.status()) && "SEAT".equals(row.lastHumanRole())
                ? instant(row.lastHumanAt().plusMinutes(5)) : null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SupportData.Queue queue() {
        var stats = repo.stats();
        var rows = repo.waiting();
        var items = new ArrayList<SupportData.QueueItem>();
        for (var row : rows) items.add(new SupportData.QueueItem(row.id(), buyerName(row),
            instant(row.queuedAt()), items.size() + 1L));
        return new SupportData.Queue(items, stats.waitingCount(), stats.onlineSeatCount(),
            stats.servingSeatCount(), stats.occupiedSlots());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SupportData.Page mine(String user, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw TradeException.invalid("页码或每页数量无效");
        return new SupportData.Page(repo.owned(user, (page - 1L) * size, size).stream()
            .map(row -> view(row, user, true)).toList(), repo.ownedCount(user), page, size);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public SupportData.Page left(String user,int page,int size) {
        if (page<1 || size<1 || size>100) throw TradeException.invalid("分页参数无效");
        return new SupportData.Page(repo.left((page-1L)*size,size).stream()
            .map(row -> view(row,user,true)).toList(),repo.leftCount(),page,size);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED,noRollbackFor=TradeException.class)
    public SupportData.Conversation claim(String user,long id) {
        repo.lockQueue();
        var row=repo.lockConversation(id);
        if (row==null) throw missing("CONVERSATION_NOT_FOUND");
        if (!"LEFT_MESSAGE".equals(row.status()) || row.ownerId()!=null)
            throw conflict("SUPPORT_OWNER_CHANGED","留言已被认领或买家已重新咨询");
        if (repo.reconcile(user)>0) queueChanged();
        var seat=repo.seat(user);
        if (seat==null || !seat.available()) throw conflict("SEAT_CAPACITY_CONFLICT","请上线并确保有空闲接待位");
        repo.claim(id,user);
        repo.occupancy(user,1);
        var claimed=repo.conversation(id);
        repo.event(claimed,null,user,"CLAIMED",null,null,null);
        changed(claimed,null);
        queueChanged();
        return view(claimed,user,true);
    }

    @Transactional(readOnly = true)
    public List<SupportData.Seat> seats() {
        return repo.seats().stream().map(SupportService::seatView).toList();
    }

    public SupportData.Seat availability(String user, SupportData.Availability input) {
        if (!"ONLINE".equals(input.availability()) && !"AWAY".equals(input.availability())) {
            throw TradeException.invalid("接待状态无效");
        }
        repo.lockQueue();
        repo.touchSeat(user, capacity);
        repo.reconcile(user);
        var seat = repo.seat(user);
        if (seat == null) throw missing("SEAT_NOT_FOUND");
        int limit = input.capacity() == null ? seat.capacity() : input.capacity();
        if (limit < 1 || limit > 20) throw TradeException.invalid("坐席容量必须在 1 至 20 之间");
        if (limit < seat.occupied()) throw conflict("SEAT_CAPACITY_CONFLICT", "容量小于当前接待数");
        repo.availability(user, input.availability(), limit);
        match();
        queueChanged();
        return seatView(repo.seat(user));
    }

    public void presence(String user, boolean connected) {
        repo.lockQueue();
        if (connected) {
            if (repo.overdueSeats().contains(user)) disconnect(user);
            else for (var candidate:repo.serving(user)) expire(repo.lockConversation(candidate.id()),false);
            repo.touchSeat(user, capacity);
        }
        repo.presence(user, connected, grace);
        if (connected) {
            repo.reconcile(user);
            match();
        }
        queueChanged();
    }

    @Transactional(isolation=Isolation.READ_COMMITTED,noRollbackFor=TradeException.class)
    public SupportData.Conversation end(String user, boolean admin, long id) {
        repo.lockQueue();
        var row = access(user, admin, id, true);
        if (expire(row,offline(row))) {
            match();
            queueChanged();
            throw conflict("QUEUE_STATE_CONFLICT","会话状态已变化，请刷新");
        }
        if (!admin && "ENDED".equals(row.status())) return view(row, user, false);
        if (!admin && !"WAITING".equals(row.status())) throw conflict("QUEUE_STATE_CONFLICT", "会话已经进入接待");
        var invitation = repo.pending(id);
        if (invitation != null) finishInvitation(invitation, "CANCELLED");
        repo.event(row, row.ownerId(), null, "ENDED", null, null, null);
        repo.end(id);
        if (row.ownerId() != null) repo.reconcile(row.ownerId());
        changed(repo.conversation(id), row.ownerId());
        match();
        queueChanged();
        return view(repo.conversation(id), user, admin);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED,noRollbackFor=TradeException.class)
    public SupportData.Invitation invite(String user, long id, SupportData.Transfer input) {
        if (input.targetSeatId() == null || input.targetSeatId().isBlank() || input.targetSeatId().length() > 255
            || input.targetSeatId().equals(user) || input.version() == null || input.version() < 0
            || input.note() == null || input.note().isBlank() || input.note().length() > 1000) {
            throw TradeException.invalid("转接目标、版本或说明无效");
        }
        repo.lockQueue();
        var row = access(user, true, id, true);
        if (expire(row,offline(row))) {
            match();
            queueChanged();
            throw transferConflict();
        }
        if (row.version() != input.version() || repo.pending(id) != null) throw transferConflict();
        var seat = repo.seat(input.targetSeatId());
        if (seat == null || !seat.connected() || !"ONLINE".equals(seat.availability())) throw transferConflict();
        repo.event(row, user, seat.adminUserId(), "TRANSFER", "PENDING", input.note().strip(), inviteSeconds);
        var invitation = repo.pending(id);
        transferChanged(invitation);
        return invitationView(invitation);
    }

    @Transactional(readOnly = true)
    public List<SupportData.Invitation> invitations(String user) {
        return repo.invitations(user).stream().map(SupportService::invitationView).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = TradeException.class)
    public SupportData.Invitation respond(String user, long invitationId, String outcome) {
        repo.lockQueue();
        var invitation = repo.invitation(invitationId);
        if (invitation == null || (!user.equals(invitation.fromSeatId()) && !user.equals(invitation.targetSeatId()))) {
            throw missing("TRANSFER_NOT_FOUND");
        }
        if ("WITHDRAWN".equals(outcome) ? !user.equals(invitation.fromSeatId()) : !user.equals(invitation.targetSeatId())) {
            throw new TradeException(HttpStatus.FORBIDDEN, "FORBIDDEN", "该操作仅限邀请指定的坐席");
        }
        if (outcome.equals(invitation.status())) return invitationView(invitation);
        if (!"PENDING".equals(invitation.status()) || !invitation.expiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))) {
            throw transferConflict();
        }
        var row = repo.lockConversation(invitation.conversationId());
        if (row == null || row.roundNo() != invitation.roundNo() || row.version() != invitation.conversationVersion()
            || !Objects.equals(row.ownerId(), invitation.fromSeatId())) {
            throw transferConflict();
        }
        if (!"SERVING".equals(row.status())) throw transferConflict();
        if (expire(row,offline(row))) {
            match();
            queueChanged();
            throw transferConflict();
        }
        if ("ACCEPTED".equals(outcome)) {
            if (repo.reconcile(user)>0) queueChanged();
            var target = repo.seat(user);
            if (target == null || !target.available()) {
                finishInvitation(invitation, "UNAVAILABLE");
                throw conflict("SEAT_CAPACITY_CONFLICT", "目标坐席没有可用接待位，请另选坐席");
            }
            repo.assign(row.id(), user);
            repo.reconcile(row.ownerId());
            repo.occupancy(user, 1);
            var updated = repo.conversation(row.id());
            add(updated, null, "SYSTEM", null, "已为你更换接待客服：" + target.displayName(), null, null);
            changed(updated, row.ownerId());
        }
        finishInvitation(invitation, outcome);
        if ("ACCEPTED".equals(outcome)) {
            match();
            queueChanged();
        }
        return invitationView(repo.invitation(invitationId));
    }

    public void restoreSeats() {
        repo.lockQueue();
        repo.recoverSeats(grace);
        repo.refreshOccupancy();
        for (long id:repo.overdueConversations()) expire(repo.lockConversation(id),false);
    }

    public List<String> recover() {
        repo.lockQueue();
        for (var invitation : repo.expiredInvitations()) finishInvitation(invitation, "EXPIRED");
        boolean updated=false;
        for (long id:repo.overdueConversations()) updated |= expire(repo.lockConversation(id),false);
        var offline=repo.overdueSeats();
        for (String seat:offline) disconnect(seat);
        if (match() || updated || !offline.isEmpty()) queueChanged();

        // 正常匹配失败才领取批次。队列行已锁定，多个实例共用数据库时间和游标。
        if (!repo.waitingBuyer() || !repo.checkDue() || repo.candidate()!=null) return List.of();
        String cursor=repo.seatCursor();
        var batch=repo.onlineBatch(cursor);
        if (batch.isEmpty() && cursor!=null) batch=repo.onlineBatch(null);
        if (!batch.isEmpty()) repo.recordBatch(batch.get(batch.size()-1));
        return batch;
    }

    // 每次只处理一名坐席，队列忙时让业务先行。名单可能已经过期，锁内重新核对。
    public void checkSeat(String user) {
        if (repo.tryQueue()==null || !repo.waitingBuyer()) return;
        var seat=repo.seat(user);
        if (seat==null || !seat.connected() || !"ONLINE".equals(seat.availability())) return;
        if (repo.reconcile(user)>0) {
            match(1);
            queueChanged();
        }
    }

    private boolean offline(Conversation row) {
        return row.ownerId()!=null && repo.overdueSeats().contains(row.ownerId());
    }

    private void disconnect(String seat) {
        for (var invitation:repo.invitations(seat)) finishInvitation(invitation,"CANCELLED");
        for (var candidate:repo.serving(seat)) {
            var row=repo.lockConversation(candidate.id());
            if (row!=null && row.roundNo()==candidate.roundNo() && seat.equals(row.ownerId()))
                expire(row,true);
        }
        repo.clearOfflineDue(seat);
    }

    // 调用方先锁队列再锁会话。只看当前轮真人发言，不让转接、已读或系统提示续时。
    private boolean expire(Conversation row,boolean disconnected) {
        if (row==null || row.lastHumanAt()==null) return false;
        boolean serving="SERVING".equals(row.status());
        if (!serving && !"WAITING".equals(row.status())) return false;
        var now=LocalDateTime.now(ZoneOffset.UTC);
        String outcome;
        if ("SEAT".equals(row.lastHumanRole())) {
            if (serving && !disconnected && now.isBefore(row.lastHumanAt().plusMinutes(5))) return false;
            outcome="ENDED";
        } else if ("BUYER".equals(row.lastHumanRole())) {
            var start=row.claimedAt()==null ? row.lastHumanAt() : row.claimedAt();
            if (!now.isBefore(start.plusMinutes(15)) || (disconnected && row.claimedAt()!=null))
                outcome="LEFT_MESSAGE";
            else if (serving && disconnected) outcome="REQUEUED";
            else return false;
        } else return false;
        var invitation=repo.pending(row.id());
        if (invitation!=null) finishInvitation(invitation,"CANCELLED");
        switch (outcome) {
            case "ENDED" -> repo.end(row.id());
            case "LEFT_MESSAGE" -> repo.leaveMessage(row.id());
            default -> repo.requeue(row.id());
        }
        if (row.ownerId()!=null) repo.reconcile(row.ownerId());
        var updated=repo.conversation(row.id());
        repo.event(updated,row.ownerId(),null,outcome,null,null,null);
        changed(updated,row.ownerId());
        return true;
    }

    private boolean match() { return match(30); }

    private boolean match(int limit) {
        boolean changed = false;
        for (int i = 0; i < limit; i++) {
            Seat seat = repo.candidate();
            if (seat == null) break;
            Conversation row = repo.firstWaiting();
            if (row == null) break;
            if (expire(row,false)) {
                changed=true;
                continue;
            }
            // 低估时也不能超配，纠正后按最新占用重新选择。
            if (repo.reconcile(seat.adminUserId())>0) {
                changed=true;
                seat=repo.seat(seat.adminUserId());
                if (seat==null || !seat.available()) continue;
            }
            repo.assign(row.id(), seat.adminUserId());
            repo.occupancy(seat.adminUserId(), 1);
            repo.event(row, null, seat.adminUserId(), "ASSIGNED", null, null, null);
            changed(repo.conversation(row.id()), null);
            changed = true;
        }
        return changed;
    }

    private void enqueue(Conversation row, boolean newRound) {
        repo.incrementQueue();
        repo.enqueue(row.id(), repo.queueNumber(), newRound);
    }

    private void add(Conversation row, String user, String role, String key, String body, String order, String sale) {
        if ("BUYER".equals(role) && "SEAT".equals(row.lastHumanRole())) {
            repo.incrementQueue();
            repo.waitNumber(row.id(),repo.queueNumber());
        }
        long seq = row.lastSeq() + 1;
        repo.addMessage(row.id(), seq, user, role, key, body, order, sale);
        repo.advanceMessage(row.id(), seq, role);
        events.publishEvent(new Notice(row.buyerId(), row.ownerId(), false,
            new SupportData.Event("MESSAGE_CREATED", row.id(), seq, row.version(), null)));
    }

    private void changed(Conversation row, String previousSeat) {
        events.publishEvent(new Notice(row.buyerId(), row.ownerId(), false,
            new SupportData.Event("CONVERSATION_CHANGED", row.id(), row.lastSeq(), row.version(), null)));
        if (previousSeat != null && !previousSeat.equals(row.ownerId())) {
            events.publishEvent(new Notice(null, previousSeat, false,
                new SupportData.Event("CONVERSATION_CHANGED", row.id(), null, row.version(), null)));
        }
    }

    private void queueChanged() {
        events.publishEvent(new Notice(null, null, true, new SupportData.Event("QUEUE_CHANGED", null, null, null, null)));
    }

    private void finishInvitation(Invitation row, String state) {
        repo.closeInvitation(row.id(), state);
        transferChanged(row);
    }

    private void transferChanged(Invitation row) {
        var event = new SupportData.Event("TRANSFER_CHANGED", row.conversationId(), null, null, row.id());
        events.publishEvent(new Notice(null, row.fromSeatId(), false, event));
        events.publishEvent(new Notice(null, row.targetSeatId(), false, event));
    }

    private Conversation access(String user, boolean admin, long id, boolean lock) {
        var row = lock ? repo.lockConversation(id) : repo.conversation(id);
        if (row == null || (!admin && !user.equals(row.buyerId()))) throw missing("CONVERSATION_NOT_FOUND");
        if (admin && !user.equals(row.ownerId())) {
            if (lock) throw conflict("SUPPORT_OWNER_CHANGED", "会话归属已变更，请刷新");
            throw missing("CONVERSATION_NOT_FOUND");
        }
        return row;
    }

    private SupportData.Conversation view(Conversation row, String user, boolean admin) {
        long read = admin ? repo.seatRead(row.id(), user) : row.buyerReadSeq();
        return new SupportData.Conversation(row.id(), row.status(), row.ownerId(), ownerName(row),
            admin ? buyerName(row) : null, row.roundNo(), instant(row.queuedAt()), row.lastSeq(), read,
            repo.unread(row.id(), read, admin ? "SEAT" : "BUYER"), row.needsReply(), row.version(), instant(row.updatedAt()));
    }

    private SupportData.Message message(Conversation row, Message msg) {
        var order = msg.orderNo() == null ? null : repo.orderCard(row.buyerId(), msg.orderNo());
        var sale = msg.afterSaleRequestId() == null ? null : repo.saleCard(row.buyerId(), msg.afterSaleRequestId());
        var sender = "SEAT".equals(msg.senderRole()) ? repo.seat(msg.senderId()) : null;
        return new SupportData.Message(msg.seq(), msg.senderRole(), sender == null ? null : sender.displayName(),
            msg.clientMessageId(), msg.body(), instant(msg.createdAt()),
            order == null ? null : new SupportData.OrderCard(order.orderNo(), OrderService.displayState(order.status()),
                order.total() == null ? null : Money.format(order.total())),
            sale == null ? null : new SupportData.AfterSaleCard(sale.requestId(), sale.orderNo(), sale.status()));
    }

    private String ownerName(Conversation row) {
        if (row.ownerId() == null) return null;
        var seat = repo.seat(row.ownerId());
        return seat == null ? "商城客服" : seat.displayName();
    }

    private String buyerName(Conversation row) {
        String name = repo.nickname(row.buyerId());
        return name == null || name.isBlank() ? "买家" : name.substring(0, name.offsetByCodePoints(0, 1)) + "*";
    }

    private static SupportData.Seat seatView(Seat seat) {
        return new SupportData.Seat(seat.adminUserId(), seat.displayName(),
            seat.connected() ? seat.availability() : "OFFLINE", seat.capacity(), seat.occupied(), seat.version());
    }

    private static SupportData.Invitation invitationView(Invitation row) {
        return new SupportData.Invitation(row.id(), row.conversationId(), row.fromSeatId(), row.targetSeatId(),
            row.note(), row.status(), instant(row.expiresAt()));
    }

    private static String cardNumber(String input) {
        if (input == null || input.isBlank()) return null;
        if (input.length() > 255) throw TradeException.invalid("卡片编号无效");
        return input.strip();
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static TradeException missing(String code) {
        return new TradeException(HttpStatus.NOT_FOUND, code, "记录不存在");
    }

    private static TradeException transferConflict() {
        return conflict("TRANSFER_CONFLICT", "转接状态已变化，请刷新");
    }

    private static TradeException conflict(String code, String message) {
        return new TradeException(HttpStatus.CONFLICT, code, message);
    }
}
