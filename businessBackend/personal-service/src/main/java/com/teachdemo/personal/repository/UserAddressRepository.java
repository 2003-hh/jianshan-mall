package com.teachdemo.personal.repository;

import com.teachdemo.personal.dto.address.AddressInput;
import com.teachdemo.personal.dto.address.AddressResponse;
import com.teachdemo.personal.entity.UserAddress;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface UserAddressRepository {

    List<AddressResponse> list(@Param("userId") String userId);

    AddressResponse find(@Param("userId") String userId, @Param("id") long id);

    boolean hasAddresses(@Param("userId") String userId);

    Long findLatestId(@Param("userId") String userId);

    void insert(@Param("row") UserAddress row);

    void update(@Param("userId") String userId, @Param("id") long id, @Param("input") AddressInput input);

    void delete(@Param("userId") String userId, @Param("id") long id);

    void clearDefault(@Param("userId") String userId);

    void setDefault(@Param("userId") String userId, @Param("id") long id);
}
