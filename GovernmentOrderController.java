package сontroller.order.government;

import model.order.government.GovernmentOrder;
import model.order.government.GovernmentOrderItem;
import service.order.government.GovernmentOrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
public class GovernmentOrderController {

    private final GovernmentOrderService orderService;

    public GovernmentOrderController(GovernmentOrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(@Valid @RequestBody CreateOrderRequest request) {
        List<GovernmentOrderItem> domainItems = request.items().stream()
                .map(item -> new GovernmentOrderItem(item.productId(), item.quantity(), item.unitPrice()))
                .toList();

        GovernmentOrder order = orderService.createOrder(request.customerId(), domainItems);
        return ResponseEntity.status(HttpStatus.CREATED).body(OrderResponse.fromDomain(order));
    }

    @PatchMapping("/{id}/complete")
    public ResponseEntity<OrderResponse> completeOrder(@PathVariable UUID id) {
        GovernmentOrder order = orderService.completeOrder(id);

        // Запуск асинхронного пайплайна без блокировки HTTP-ответа
        orderService.processPostCompletionPipelineAsync(order);

        return ResponseEntity.ok(OrderResponse.fromDomain(order));
    }

    // Records для сложных запросов и ответов
    public record CreateOrderRequest(
            @NotNull(message = "Customer ID must not be null") UUID customerId,
            @NotEmpty(message = "Order must contain at least one item")
            @Valid List<ItemDto> items
    ) {
    }

    public record ItemDto(
            @NotNull UUID productId,
            @Min(value = 1, message = "Quantity must be at least 1") int quantity,
            @NotNull @Positive(message = "Price must be positive") BigDecimal unitPrice
    ) {
    }

    public record OrderResponse(
            UUID id,
            UUID customerId,
            BigDecimal totalAmount,
            String status,
            List<ItemResponseDto> items
    ) {
        public static OrderResponse fromDomain (GovernmentOrder order){
            var itemsDto = order.getItems().stream()
                    .map(i -> new ItemResponseDto(i.getProductId(), i.getQuantity(), i.getUnitPrice()))
                    .toList();
            return new OrderResponse(order.getId(), order.getCustomerId(), order.getTotalAmount(), order.getStatus().name(), itemsDto);
        }
    }

    public record ItemResponseDto(UUID productId, int quantity, BigDecimal unitPrice) {
    }
}
