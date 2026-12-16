package com.teachdemo.seckill.controller;

import com.teachdemo.seckill.dto.ActivityData.*;
import com.teachdemo.seckill.dto.ApiResponse;
import com.teachdemo.seckill.service.*;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import static com.teachdemo.seckill.dto.ApiResponse.ok;

@RestController
@RequestMapping("/api/admin/seckill/activities")
class ActivityController {
    private final ActivityStore store;
    private final TransferWorker worker;

    ActivityController(ActivityStore store, TransferWorker worker) {
        this.store = store;
        this.worker = worker;
    }

    @GetMapping
    ApiResponse<Page> list(@RequestParam(required=false) String keyword, @RequestParam(required=false) Status status,
                           @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return ok(store.list(keyword,status,page,size));
    }

    @GetMapping("/{id}")
    ApiResponse<View> detail(@PathVariable long id) { return ok(store.detail(id)); }

    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    ApiResponse<View> create(@RequestBody Draft draft, @AuthenticationPrincipal String user) {
        return ok(store.save(null,draft,user));
    }

    @PutMapping("/{id}")
    ApiResponse<View> edit(@PathVariable long id, @RequestBody Draft draft, @AuthenticationPrincipal String user) {
        return ok(store.save(id,draft,user));
    }

    @DeleteMapping("/{id}")
    ApiResponse<Void> delete(@PathVariable long id) {
        store.delete(id);
        return ok(null);
    }

    @PostMapping("/{id}/publish")
    ResponseEntity<ApiResponse<View>> publish(@PathVariable long id) { return result(id,store.publish(id)); }

    @PostMapping("/{id}/cancel")
    ResponseEntity<ApiResponse<View>> cancel(@PathVariable long id) { return result(id,store.stop(id,Status.CANCELLED)); }

    @PostMapping("/{id}/end")
    ResponseEntity<ApiResponse<View>> end(@PathVariable long id) { return result(id,store.stop(id,Status.ENDED)); }

    private ResponseEntity<ApiResponse<View>> result(long id, String task) {
        worker.process(task);
        var view = store.detail(id);
        boolean pending = view.status() == Status.PUBLISHING || view.items().stream().anyMatch(i -> i.pendingReturnStock()>0);
        return ResponseEntity.status(pending ? 202 : 200).body(ok(view));
    }

    @ExceptionHandler(ActivityException.class)
    ResponseEntity<ApiResponse<Void>> business(ActivityException ex) {
        return ResponseEntity.status(ex.status).body(ApiResponse.error(ex.code,ex.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> invalid() {
        return ResponseEntity.badRequest().body(ApiResponse.error("INVALID_INPUT","请求参数格式无效，时间须带时区"));
    }
}
