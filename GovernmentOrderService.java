package service.order.government;

import model.order.government.GovernmentOrder;
import model.order.government.GovernmentOrderItem;
import repository.government.GovernmentOrderRepository;
import config.port.ExternalNotificationPort;
import exception.order.OrderNotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Service
@Transactional(readOnly = true)
public class GovernmentOrderService {

    private static final Logger log = LoggerFactory.getLogger(GovernmentOrderService.class);

    private final GovernmentOrderRepository orderRepository;
    private final ExternalNotificationPort notificationPort;
    private final Executor asyncExecutor;
    private final MeterRegistry meterRegistry;

    @Autowired
    public GovernmentOrderService(
            GovernmentOrderRepository orderRepository,
            ExternalNotificationPort notificationPort,
            @Qualifier("asyncExecutor") Executor asyncExecutor,
            MeterRegistry meterRegistry) {
        this.orderRepository = orderRepository;
        this.notificationPort = notificationPort;
        this.asyncExecutor = asyncExecutor;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public GovernmentOrder createOrder(UUID customerId, List<GovernmentOrderItem> items) {
        log.info("Initiating creation of order for customer: {}", customerId);

        GovernmentOrder order = new GovernmentOrder(null, customerId, items, 0L);
        GovernmentOrder savedOrder = orderRepository.save(order);

        // Сбор бизнес-метрики Prometheus
        meterRegistry.counter("business.orders.created.count", "status", "success").increment();

        return savedOrder;
    }

    @Transactional
    public GovernmentOrder completeOrder(UUID orderId) {
        log.info("Completing order with ID: {}", orderId);

        GovernmentOrder order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        order.complete();
        GovernmentOrder updatedOrder = orderRepository.save(order);

        // Паттерн Transactional Outbox: сохраняем события в этой же транзакции БД
        orderRepository.saveOutboxEvents(order.getDomainEvents());
        order.clearDomainEvents();

        return updatedOrder;
    }

    // Композиция асинхронных операций pipeline
    public CompletableFuture<Void> processPostCompletionPipelineAsync(GovernmentOrder order) {
        log.info("Starting asynchronous post-completion pipeline for order {}", order.getId());

        // 1. Асинхронно обогащаем данные (запрос к внешней CRM)
        CompletableFuture<String> crmTask = CompletableFuture.supplyAsync(() -> {
            log.debug("Fetching customer segment from external CRM for customer: {}", order.getCustomerId());
            return notificationPort.getCustomerSegment(order.getCustomerId());
        }, asyncExecutor);

        // 2. Асинхронно отправляем пуш-уведомление на основе данных из CRM
        CompletableFuture<Void> notificationTask = crmTask.thenAcceptAsync(segment -> {
            log.debug("Sending notification for segment: {}", segment);
            notificationPort.sendOrderCompletedNotification(order.getId(), order.getCustomerId(), segment);
        }, asyncExecutor);

        // 3. Обработка ошибок в асинхронной цепочке
        return notificationTask.exceptionally(ex -> {
            log.error("Failed to execute post-completion pipeline for order {}. Reason: {}",
                    order.getId(), ex.getMessage(), ex);
            // Запись ошибки в кастомные метрики для алертинга
            meterRegistry.counter("business.orders.async.failures").increment();
            return null;
        });
    }
}
