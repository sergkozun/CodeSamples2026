package service.order.government;

import model.order.government.GovernmentOrder;
import model.order.government.GovernmentOrderItem;
import config.port.ExternalNotificationPort;
import repository.government.GovernmentOrderRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceComplexTest {

    @Mock
    private GovernmentOrderRepository orderRepository;
    @Mock
    private ExternalNotificationPort notificationPort;
    @Mock
    private Executor asyncExecutor;
    @Mock
    private MeterRegistry meterRegistry;
    @Mock
    private Counter mockCounter;

    @InjectMocks
    private GovernmentOrderService orderService;

    @BeforeEach
    void setUp() {
        // Заглушка для счетчика метрик
        lenient().when(meterRegistry.counter(anyString(), any(String[].class))).thenReturn(mockCounter);
    }

    @Test
    void completeOrder_ShouldSaveEventsToOutbox() {
        // Given
        UUID orderId = UUID.randomUUID();
        List<GovernmentOrderItem> items = List.of(new GovernmentOrderItem(UUID.randomUUID(), 2, BigDecimal.valueOf(50.00)));
        GovernmentOrder testOrder = newGovernmentOrder(orderId, UUID.randomUUID(), items, 1L);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(testOrder));
        when(orderRepository.save(any(GovernmentOrder.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        GovernmentOrder result = orderService.completeOrder(orderId);

        // Then
        assertNotNull(result);
        verify(orderRepository).save(testOrder);
        verify(orderRepository).saveOutboxEvents(anyList()); // Проверяем паттерн Outbox
        assertTrue(testOrder.getDomainEvents().isEmpty(), "Domain events must be cleared after save");
    }

    @Test
    void processPostCompletionPipelineAsync_ShouldExecuteSuccessfully() throws Exception {
        // Given
        GovernmentOrder order = new GovernmentOrder(UUID.randomUUID(), UUID.randomUUID(),
                List.of(new GovernmentOrderItem(UUID.randomUUID(), 1, BigDecimal.TEN)), 1L);

        // Имитируем прямой запуск переданной задачи в том же потоке для тестов
        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(asyncExecutor).execute(any(Runnable.class));

        when(notificationPort.getCustomerSegment(order.getCustomerId())).thenReturn("VIP");

        // When
        CompletableFuture<Void> pipeline = orderService.processPostCompletionPipelineAsync(order);
        pipeline.get(); // Ожидаем завершения синхронизированной таски

        // Then
        verify(notificationPort).getCustomerSegment(order.getCustomerId());
        verify(notificationPort).sendOrderCompletedNotification(order.getId(), order.getCustomerId(), "VIP");
        verifyNoInteractions(mockCounter); // Метрика ошибок не должна вызываться
    }
}
