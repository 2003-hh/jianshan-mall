package com.teachdemo.personal.controller;

import com.teachdemo.personal.dto.address.AddressInput;
import com.teachdemo.personal.dto.address.AddressResponse;
import com.teachdemo.personal.dto.common.ApiResponse;
import com.teachdemo.personal.service.AddressService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/mall/addresses")
public class AddressController {

    private final AddressService addresses;

    public AddressController(AddressService addresses) {
        this.addresses = addresses;
    }

    @GetMapping
    public ApiResponse<List<AddressResponse>> list(@AuthenticationPrincipal String userId) {
        return ApiResponse.success(addresses.list(userId));
    }

    @GetMapping("/{id}")
    public ApiResponse<AddressResponse> get(@AuthenticationPrincipal String userId, @PathVariable long id) {
        return ApiResponse.success(addresses.get(userId, id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AddressResponse> create(@AuthenticationPrincipal String userId, @Valid @RequestBody AddressInput input) {
        return ApiResponse.success(addresses.create(userId, input));
    }

    @PutMapping("/{id}")
    public ApiResponse<AddressResponse> update(@AuthenticationPrincipal String userId, @PathVariable long id,
                                               @Valid @RequestBody AddressInput input) {
        return ApiResponse.success(addresses.update(userId, id, input));
    }

    @PutMapping("/{id}/default")
    public ApiResponse<AddressResponse> setDefault(@AuthenticationPrincipal String userId, @PathVariable long id) {
        return ApiResponse.success(addresses.setDefault(userId, id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal String userId, @PathVariable long id) {
        addresses.delete(userId, id);
        return ApiResponse.success(null);
    }
}
