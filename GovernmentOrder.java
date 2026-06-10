package model.order.government;

import model.order.event.OrderCompletedEvent;
import model.order.event.OrderEvent;
import model.order.status.OrderStatus;
import exception.order.BusinessRuleException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public class GovernmentOrder {
    private final UUID id;
    private final UUID customerId;
    private final List<GovernmentOrderItem> items;
    private final Instant createdAt;

    private BigDecimal totalAmount;
    private OrderStatus status;
    private Long version; // Для оптимистической блокировки (Optimistic Locking)

    private final List<OrderEvent> domainEvents = new ArrayList<>();

    public GovernmentOrder(UUID id, UUID customerId, List<GovernmentOrderItem> items, Long version) {
        validateConstructorArgs(customerId, items);
        this.id = id != null ? id : UUID.randomUUID();
        this.customerId = customerId;
        this.items = new ArrayList<>(items);
        this.status = OrderStatus.CREATED;
        this.createdAt = Instant.now();
        this.version = version;
        recalculateTotal();
    }

    private void validateConstructorArgs(UUID customerId, List<GovernmentOrderItem> items) {
        if (customerId == null) throw new IllegalArgumentException("Customer ID cannot be null");
        if (items == null || items.isEmpty()) throw new IllegalArgumentException("Order must contain at least one item");
    }

    // Расчет стоимости с учетом бизнес-правил (например, накопительная скидка)
    public void recalculateTotal() {
        this.totalAmount = items.stream()
                .map(GovernmentOrderItem::getTotalPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Бизнес-правило: если сумма > 10000, даем автоматическую скидку 5%
        if (this.totalAmount.compareTo(new BigDecimal("10000.00")) > 0) {
            this.totalAmount = this.totalAmount.multiply(new BigDecimal("0.95"));
        }
    }

    // Перевод статуса с жесткой проверкой инвариантов
    public void complete() {
        if (this.status != OrderStatus.CREATED) {
            throw new BusinessRuleException("Order %s cannot be completed from status %s".formatted(id, status));
        }
        this.status = OrderStatus.COMPLETED;

        // Регистрируем событие домена для Transactional Outbox
        this.domainEvents.add(new OrderCompletedEvent(this.id, this.customerId, this.totalAmount, Instant.now()));
    }

    public void cancel(String reason) {
        if (this.status == OrderStatus.COMPLETED || this.status == OrderStatus.DELIVERED) {
            throw new BusinessRuleException("Cannot cancel an already processed order");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Cancellation reason must be provided");
        }
        this.status = OrderStatus.CANCELLED;
    }

    // Управление событиями
    public List<OrderEvent> getDomainEvents() {
        return Collections.unmodifiableList(domainEvents);
    }

    public void clearDomainEvents() {
        this.domainEvents.clear();
    }

    // Геттеры
    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public List<GovernmentOrderItem> getItems() { return Collections.unmodifiableList(items); }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public OrderStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getVersion() { return version; }
}
