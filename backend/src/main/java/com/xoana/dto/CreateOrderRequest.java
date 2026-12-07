package com.xoana.dto;

import com.xoana.model.Order;
import com.xoana.model.ProductOptions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.List;
import java.util.Map;
import jakarta.validation.constraints.Pattern;

@Data
public class CreateOrderRequest {
    @NotEmpty
    @Size(max = 100)
    @Valid
    private List<@NotNull OrderItemRequest> items;
    @Size(max = 500)
    @NotBlank
    private String shippingAddress;
    @Size(max = 100)
    @NotBlank
    private String contactName;
    @Size(max = 20)
    @NotBlank
    private String contactPhone;
    @NotNull
    private Order.PaymentMethod paymentMethod;
    @Size(max = 500)
    private String remark;
    // Optional idempotency key: repeating a submission with the same token returns the first order.
    @Size(max = 64)
    private String clientToken;

    @Data
    public static class OrderItemRequest {
        @NotNull
        @Positive
        private Long productId;
        @NotNull
        @Positive
        private Integer quantity;
        @NotNull
        @Size(max = ProductOptions.MAX_GROUPS)
        private Map<@NotBlank @Pattern(regexp = ProductOptions.ID_PATTERN) String,
                @NotBlank @Pattern(regexp = ProductOptions.ID_PATTERN) String> selectedOptions = Map.of();
    }
}
