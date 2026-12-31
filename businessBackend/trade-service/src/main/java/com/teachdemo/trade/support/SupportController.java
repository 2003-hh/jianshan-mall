package com.teachdemo.trade.support;

import com.teachdemo.trade.shared.ApiResponse;
import com.teachdemo.trade.shared.TradeException;
import com.teachdemo.trade.support.SupportData.*;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.teachdemo.trade.shared.ApiResponse.ok;

@RestController
class SupportController {
    private static final String BUYER = "/api/mall/support";
    private static final String ADMIN = "/api/admin/support";
    private static final String CONV = "/conversations/{id}";
    private final SupportService support;

    SupportController(SupportService support) { this.support = support; }

    record Version(Long version) {
        long required() {
            if (version==null || version<1) throw TradeException.invalid("请提供草稿版本");
            return version;
        }
    }

    @PostMapping(BUYER + CONV + "/after-sale-drafts/{draftId}/confirm")
    ApiResponse<Draft> confirm(@AuthenticationPrincipal String user,@PathVariable long id,
                               @PathVariable long draftId,@RequestBody Version input) {
        return ok(support.decide(user,id,draftId,input.required(),true));
    }

    @PostMapping(BUYER + CONV + "/after-sale-drafts/{draftId}/cancel")
    ApiResponse<Draft> cancelDraft(@AuthenticationPrincipal String user,@PathVariable long id,
                                   @PathVariable long draftId,@RequestBody Version input) {
        return ok(support.decide(user,id,draftId,input.required(),false));
    }

    @GetMapping("/api/admin/after-sales/{requestId}/support-messages")
    ApiResponse<java.util.Map<String,List<Message>>> history(@PathVariable String requestId) {
        return ok(java.util.Map.of("items",support.history(requestId).items()));
    }

    @PostMapping(BUYER + "/conversations")
    ApiResponse<Conversation> open(@AuthenticationPrincipal String user) { return ok(support.open(user)); }

    @GetMapping({BUYER + CONV, ADMIN + CONV})
    ApiResponse<Conversation> detail(Authentication user, @PathVariable long id) {
        return ok(support.detail(user.getName(), admin(user), id));
    }

    @GetMapping({BUYER + CONV + "/messages", ADMIN + CONV + "/messages"})
    ApiResponse<Messages> messages(Authentication user, @PathVariable long id,
                                   @RequestParam(required = false) Long afterSeq,
                                   @RequestParam(required = false) Long beforeSeq, @RequestParam(defaultValue = "30") int size) {
        return ok(support.messages(user.getName(), admin(user), id, afterSeq, beforeSeq, size));
    }

    @PostMapping({BUYER + CONV + "/messages", ADMIN + CONV + "/messages"})
    ApiResponse<Message> send(Authentication user, @PathVariable long id, @RequestBody Send input,
                             jakarta.servlet.http.HttpServletRequest request) {
        return ok(support.send(user.getName(), admin(user), id, input,
            admin(user) ? null : com.teachdemo.trade.integration.UpstreamClient.cookie(request)));
    }

    @PostMapping(BUYER + CONV + "/handoff")
    ApiResponse<Conversation> handoff(@AuthenticationPrincipal String user,@PathVariable long id,@RequestBody Handoff input) {
        return ok(support.handoff(user,id,input.roundNo()));
    }

    @PutMapping({BUYER + CONV + "/read", ADMIN + CONV + "/read"})
    ApiResponse<Conversation> read(Authentication user, @PathVariable long id, @RequestBody Read input) {
        return ok(support.read(user.getName(), admin(user), id, input.lastReadSeq()));
    }

    @GetMapping(BUYER + CONV + "/queue-status")
    ApiResponse<QueueStatus> status(@AuthenticationPrincipal String user, @PathVariable long id) {
        return ok(support.queueStatus(user, id));
    }

    @PostMapping(BUYER + CONV + "/cancel")
    ApiResponse<Conversation> cancel(@AuthenticationPrincipal String user, @PathVariable long id) {
        return ok(support.end(user, false, id));
    }

    @GetMapping(ADMIN + "/queue")
    ApiResponse<Queue> queue() { return ok(support.queue()); }

    @GetMapping(ADMIN + "/seats")
    ApiResponse<List<Seat>> seats() { return ok(support.seats()); }

    @PutMapping(ADMIN + "/seats/me/availability")
    ApiResponse<Seat> availability(@AuthenticationPrincipal String user, @RequestBody Availability input) {
        return ok(support.availability(user, input));
    }

    @GetMapping(ADMIN + "/conversations")
    ApiResponse<Page> mine(@AuthenticationPrincipal String user, @RequestParam(defaultValue = "mine") String scope,
                           @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        if ("left".equals(scope)) return ok(support.left(user,page,size));
        if (!"mine".equals(scope)) throw TradeException.invalid("客服会话查询范围无效");
        return ok(support.mine(user, page, size));
    }

    @PostMapping(ADMIN + CONV + "/claim")
    ApiResponse<Conversation> claim(@AuthenticationPrincipal String user,@PathVariable long id) {
        return ok(support.claim(user,id));
    }

    @PostMapping(ADMIN + CONV + "/end")
    ApiResponse<Conversation> end(@AuthenticationPrincipal String user, @PathVariable long id) {
        return ok(support.end(user, true, id));
    }

    @PostMapping(ADMIN + CONV + "/transfers")
    ApiResponse<Invitation> invite(@AuthenticationPrincipal String user, @PathVariable long id, @RequestBody Transfer input) {
        return ok(support.invite(user, id, input));
    }

    @GetMapping(ADMIN + "/transfers")
    ApiResponse<List<Invitation>> invitations(@AuthenticationPrincipal String user) { return ok(support.invitations(user)); }

    @PostMapping(ADMIN + "/transfers/{id}/{action:accept|reject|withdraw}")
    ApiResponse<Invitation> decide(@AuthenticationPrincipal String user, @PathVariable long id, @PathVariable String action) {
        String outcome = switch (action) {
            case "accept" -> "ACCEPTED";
            case "reject" -> "REJECTED";
            default -> "WITHDRAWN";
        };
        return ok(support.respond(user, id, outcome));
    }

    private static boolean admin(Authentication user) {
        return user.getAuthorities().stream().anyMatch(role -> "ROLE_ADMIN".equals(role.getAuthority()));
    }
}
