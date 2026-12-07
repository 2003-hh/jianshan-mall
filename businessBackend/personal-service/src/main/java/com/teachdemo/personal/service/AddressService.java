package com.teachdemo.personal.service;

import com.teachdemo.personal.dto.address.AddressInput;
import com.teachdemo.personal.dto.address.AddressResponse;
import com.teachdemo.personal.entity.UserAddress;
import com.teachdemo.personal.repository.UserAccountRepository;
import com.teachdemo.personal.repository.UserAddressRepository;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AddressService {

    private final UserAccountRepository accounts;
    private final UserAddressRepository addresses;

    public AddressService(UserAccountRepository accounts, UserAddressRepository addresses) {
        this.accounts = accounts;
        this.addresses = addresses;
    }

    public List<AddressResponse> list(String userId) {
        return addresses.list(userId);
    }

    public AddressResponse get(String userId, long id) {
        AddressResponse address = addresses.find(userId, id);
        if (address == null) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "ADDRESS_NOT_FOUND", "收货地址不存在");
        }
        return address;
    }

    @Transactional
    public AddressResponse create(String userId, AddressInput input) {
        lockAccount(userId);
        boolean primary = Boolean.TRUE.equals(input.primary()) || !addresses.hasAddresses(userId);
        if (primary) {
            addresses.clearDefault(userId);
        }
        UserAddress address = new UserAddress(userId, input, primary);
        addresses.insert(address);
        return get(userId, address.getId());
    }

    @Transactional
    public AddressResponse update(String userId, long id, AddressInput input) {
        lockAccount(userId);
        get(userId, id);
        addresses.update(userId, id, input);
        return get(userId, id);
    }

    @Transactional
    public AddressResponse setDefault(String userId, long id) {
        lockAccount(userId);
        AddressResponse address = get(userId, id);
        if (address.primary()) {
            return address;
        }
        addresses.clearDefault(userId);
        addresses.setDefault(userId, id);
        return get(userId, id);
    }

    @Transactional
    public void delete(String userId, long id) {
        lockAccount(userId);
        AddressResponse address = get(userId, id);
        addresses.delete(userId, id);
        if (address.primary()) {
            Long nextId = addresses.findLatestId(userId);
            if (nextId != null) {
                addresses.setDefault(userId, nextId);
            }
        }
    }

    private void lockAccount(String userId) {
        if (!"ACTIVE".equals(accounts.lockStatus(userId))) {
            throw BusinessException.unauthorized();
        }
    }
}
