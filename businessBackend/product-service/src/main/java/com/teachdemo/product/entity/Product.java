package com.teachdemo.product.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;

public record Product(long id, String code, String name, String category, String description, String highlights,
                      String imageUrl, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
                      Integer stock, Boolean active, long version, Long categoryId) {}
