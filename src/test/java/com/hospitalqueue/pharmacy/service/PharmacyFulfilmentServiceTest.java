package com.hospitalqueue.pharmacy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.pharmacy.dto.ItemAnswerRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.entity.PharmacyOrder;
import com.hospitalqueue.pharmacy.entity.PharmacyOrderItem;
import com.hospitalqueue.pharmacy.repository.PharmacyOrderItemRepository;
import com.hospitalqueue.pharmacy.repository.PharmacyOrderRepository;

/**
 * Unit tests for {@link PharmacyFulfilmentService}: repositories are faked; a real TransactionTemplate runs on a fake
 * transaction manager so rollbacks can be checked. The atomic SQL itself and the races are proven against a real database
 * in PharmacyFulfilmentIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class PharmacyFulfilmentServiceTest {

    private static final UUID ORDER_ID = UUID.randomUUID();
    private static final UUID PATIENT_ID = UUID.randomUUID();
    private static final UUID FIRST_LINE_ID = UUID.randomUUID();
    private static final UUID SECOND_LINE_ID = UUID.randomUUID();

    @Mock
    private PharmacyOrderRepository orderRepository;

    @Mock
    private PharmacyOrderItemRepository itemRepository;

    @Mock
    private PharmacyOrderService orderService;

    @Mock
    private PlatformTransactionManager transactionManager;

    private PharmacyFulfilmentService service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        service = new PharmacyFulfilmentService(orderRepository, itemRepository, orderService,
                new TransactionTemplate(transactionManager));
    }

    // ---- helpers ----

    private static PharmacyOrder storedOrder(OrderStatus status) {
        PharmacyOrder order = new PharmacyOrder(UUID.randomUUID(), PATIENT_ID, UUID.randomUUID(), UUID.randomUUID());
        ReflectionTestUtils.setField(order, "id", ORDER_ID);
        ReflectionTestUtils.setField(order, "status", status);
        return order;
    }

    private static PharmacyOrderItem line(UUID id, int requested) {
        PharmacyOrderItem line = new PharmacyOrderItem(ORDER_ID, UUID.randomUUID(), requested);
        ReflectionTestUtils.setField(line, "id", id);
        return line;
    }

    private static PharmacyOrderResponse response(OrderStatus status) {
        return new PharmacyOrderResponse(ORDER_ID, UUID.randomUUID(), PATIENT_ID, UUID.randomUUID(), UUID.randomUUID(), status,
                Instant.parse("2026-11-12T06:00:00Z"), "Kerala Medical Council", "KMC12345",
                Instant.parse("2026-11-12T05:00:00Z"), List.of());
    }

    private static ItemAnswerRequest answer(UUID lineId, int available) {
        return new ItemAnswerRequest(lineId, available);
    }

    /** A SENT order with two lines: 10 units of the first medicine and 3 of the second. */
    private void aSentOrderWithTwoLines() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.SENT)));
        when(itemRepository.findByPharmacyOrderIdIn(List.of(ORDER_ID)))
                .thenReturn(List.of(line(FIRST_LINE_ID, 10), line(SECOND_LINE_ID, 3)));
    }

    private static void assertApiError(Throwable thrown, HttpStatus status, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException exception = (ApiException) thrown;
        assertThat(exception.getStatus()).isEqualTo(status);
        assertThat(exception.getCode()).isEqualTo(code);
    }

    // ---- respond: outcomes ----

    @Test
    void respond_everythingAvailableAcceptsTheOrderAndRecordsEveryQuantity() {
        aSentOrderWithTwoLines();
        when(orderRepository.answer(ORDER_ID, "ACCEPTED")).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.ACCEPTED));

        PharmacyOrderResponse result = service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 10), answer(SECOND_LINE_ID, 3)));

        assertThat(result.status()).isEqualTo(OrderStatus.ACCEPTED);
        verify(itemRepository).setAvailable(FIRST_LINE_ID, ORDER_ID, 10);
        verify(itemRepository).setAvailable(SECOND_LINE_ID, ORDER_ID, 3);
        verify(transactionManager).commit(any());
    }

    @Test
    void respond_aMissingMedicineMakesTheOrderPartial() {
        aSentOrderWithTwoLines();
        when(orderRepository.answer(ORDER_ID, "PARTIAL")).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.PARTIAL));

        service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 10), answer(SECOND_LINE_ID, 0)));

        verify(orderRepository).answer(ORDER_ID, "PARTIAL");
        verify(itemRepository).setAvailable(SECOND_LINE_ID, ORDER_ID, 0);
    }

    @Test
    void respond_aSmallerQuantityMakesTheOrderPartialToo() {
        aSentOrderWithTwoLines();
        when(orderRepository.answer(ORDER_ID, "PARTIAL")).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.PARTIAL));

        service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 5), answer(SECOND_LINE_ID, 3)));

        verify(orderRepository).answer(ORDER_ID, "PARTIAL");
    }

    @Test
    void respond_nothingAvailableRejectsTheOrder() {
        aSentOrderWithTwoLines();
        when(orderRepository.answer(ORDER_ID, "REJECTED")).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.REJECTED));

        PharmacyOrderResponse result = service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 0), answer(SECOND_LINE_ID, 0)));

        assertThat(result.status()).isEqualTo(OrderStatus.REJECTED);
    }

    // ---- respond: refusals ----

    @Test
    void respond_unknownOrderThrowsNotFound() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 1))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));

        verifyNoInteractions(itemRepository);
    }

    @Test
    void respond_anOrderThatWasAlreadyAnsweredIsRefusedWithoutChangingAnything() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.ACCEPTED)));

        assertThatThrownBy(() -> service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 1))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "ORDER_ALREADY_ANSWERED"));

        verify(orderRepository, never()).answer(any(UUID.class), anyString());
        verifyNoInteractions(itemRepository);
    }

    @Test
    void respond_ifSomeoneAnsweredFirstInTheMeantimeNothingIsChangedAndTheTransactionRollsBack() {
        aSentOrderWithTwoLines();
        when(orderRepository.answer(ORDER_ID, "ACCEPTED")).thenReturn(0);

        assertThatThrownBy(() -> service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 10), answer(SECOND_LINE_ID, 3))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "ORDER_ALREADY_ANSWERED"));

        verify(itemRepository, never()).setAvailable(any(UUID.class), any(UUID.class), anyInt());
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void respond_anAnswerThatLeavesALineOutIsRefused() {
        aSentOrderWithTwoLines();

        assertThatThrownBy(() -> service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 10))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "INCOMPLETE_ANSWER"));

        verify(orderRepository, never()).answer(any(UUID.class), anyString());
    }

    @Test
    void respond_aLineThatIsNotInTheOrderIsRefused() {
        aSentOrderWithTwoLines();

        assertThatThrownBy(() -> service.respond(ORDER_ID,
                List.of(answer(FIRST_LINE_ID, 10), answer(UUID.randomUUID(), 3))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "UNKNOWN_ORDER_ITEM"));

        verify(orderRepository, never()).answer(any(UUID.class), anyString());
    }

    @Test
    void respond_aLineAnsweredTwiceIsRefused() {
        aSentOrderWithTwoLines();

        assertThatThrownBy(() -> service.respond(ORDER_ID,
                List.of(answer(FIRST_LINE_ID, 10), answer(FIRST_LINE_ID, 10))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "DUPLICATE_ORDER_ITEM"));

        verify(orderRepository, never()).answer(any(UUID.class), anyString());
    }

    @Test
    void respond_moreThanWasRequestedIsRefused() {
        aSentOrderWithTwoLines();

        assertThatThrownBy(() -> service.respond(ORDER_ID,
                List.of(answer(FIRST_LINE_ID, 11), answer(SECOND_LINE_ID, 3))))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.BAD_REQUEST, "INVALID_QUANTITY"));

        verify(orderRepository, never()).answer(any(UUID.class), anyString());
    }

    @Test
    void respond_ifWritingALineFailsTheStatusChangeIsRolledBackToo() {
        aSentOrderWithTwoLines();
        when(orderRepository.answer(ORDER_ID, "ACCEPTED")).thenReturn(1);
        when(itemRepository.setAvailable(FIRST_LINE_ID, ORDER_ID, 10)).thenThrow(new IllegalStateException("database is down"));

        assertThatThrownBy(() -> service.respond(ORDER_ID, List.of(answer(FIRST_LINE_ID, 10), answer(SECOND_LINE_ID, 3))))
                .isInstanceOf(IllegalStateException.class);

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    // ---- pharmacy steps ----

    @Test
    void startPreparing_movesAnAcceptedOrder() {
        when(orderRepository.move(ORDER_ID, "ACCEPTED", "PREPARING")).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.PREPARING));

        assertThat(service.startPreparing(ORDER_ID).status()).isEqualTo(OrderStatus.PREPARING);
    }

    @Test
    void startPreparing_repeatedRequestReturnsTheOrderUnchanged() {
        when(orderRepository.move(ORDER_ID, "ACCEPTED", "PREPARING")).thenReturn(0);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.PREPARING));

        assertThat(service.startPreparing(ORDER_ID).status()).isEqualTo(OrderStatus.PREPARING);
    }

    @Test
    void startPreparing_aPartialOrderCannotBePreparedUntilThePatientAccepts() {
        when(orderRepository.move(ORDER_ID, "ACCEPTED", "PREPARING")).thenReturn(0);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.PARTIAL));

        assertThatThrownBy(() -> service.startPreparing(ORDER_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "INVALID_ORDER_STATE"))
                .hasMessageContaining("PARTIAL");
    }

    @Test
    void startPreparing_unknownOrderThrowsNotFound() {
        when(orderRepository.move(ORDER_ID, "ACCEPTED", "PREPARING")).thenReturn(0);
        when(orderService.get(ORDER_ID)).thenThrow(ApiException.notFound("Pharmacy order", ORDER_ID));

        assertThatThrownBy(() -> service.startPreparing(ORDER_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));
    }

    @Test
    void markReady_movesAPreparingOrderAndRefusesOtherStates() {
        when(orderRepository.move(ORDER_ID, "PREPARING", "READY")).thenReturn(1, 0);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.READY), response(OrderStatus.ACCEPTED));

        assertThat(service.markReady(ORDER_ID).status()).isEqualTo(OrderStatus.READY);
        assertThatThrownBy(() -> service.markReady(ORDER_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "INVALID_ORDER_STATE"));
    }

    @Test
    void markCollected_movesAReadyOrderAndRefusesOtherStates() {
        when(orderRepository.move(ORDER_ID, "READY", "COLLECTED")).thenReturn(1, 0);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.COLLECTED), response(OrderStatus.PREPARING));

        assertThat(service.markCollected(ORDER_ID).status()).isEqualTo(OrderStatus.COLLECTED);
        assertThatThrownBy(() -> service.markCollected(ORDER_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "INVALID_ORDER_STATE"));
    }

    // ---- patient steps ----

    @Test
    void acceptPartial_movesAPartialOrderToAccepted() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.PARTIAL)));
        when(orderRepository.move(ORDER_ID, "PARTIAL", "ACCEPTED")).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.ACCEPTED));

        assertThat(service.acceptPartial(ORDER_ID, PATIENT_ID).status()).isEqualTo(OrderStatus.ACCEPTED);
    }

    @Test
    void acceptPartial_anotherPatientIsForbiddenAndNothingChanges() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.PARTIAL)));

        assertThatThrownBy(() -> service.acceptPartial(ORDER_ID, UUID.randomUUID()))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.FORBIDDEN, "ORDER_NOT_YOURS"));

        verify(orderRepository, never()).move(any(UUID.class), anyString(), anyString());
    }

    @Test
    void acceptPartial_unknownOrderThrowsNotFound() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.acceptPartial(ORDER_ID, PATIENT_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.NOT_FOUND, "NOT_FOUND"));
    }

    @Test
    void acceptPartial_repeatedAndWrongStateBehaveAsExpected() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.ACCEPTED)));
        when(orderRepository.move(ORDER_ID, "PARTIAL", "ACCEPTED")).thenReturn(0);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.ACCEPTED), response(OrderStatus.SENT));

        assertThat(service.acceptPartial(ORDER_ID, PATIENT_ID).status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThatThrownBy(() -> service.acceptPartial(ORDER_ID, PATIENT_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "INVALID_ORDER_STATE"));
    }

    @Test
    void decline_rejectsAnOrderThatIsNotBeingPreparedYet() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.SENT)));
        when(orderRepository.decline(ORDER_ID)).thenReturn(1);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.REJECTED));

        assertThat(service.decline(ORDER_ID, PATIENT_ID).status()).isEqualTo(OrderStatus.REJECTED);
    }

    @Test
    void decline_anotherPatientIsForbiddenAndNothingChanges() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.SENT)));

        assertThatThrownBy(() -> service.decline(ORDER_ID, UUID.randomUUID()))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.FORBIDDEN, "ORDER_NOT_YOURS"));

        verify(orderRepository, never()).decline(any(UUID.class));
    }

    @Test
    void decline_repeatedIsFineButOnceTheOrderIsBeingPreparedItIsRefused() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(storedOrder(OrderStatus.REJECTED)));
        when(orderRepository.decline(ORDER_ID)).thenReturn(0);
        when(orderService.get(ORDER_ID)).thenReturn(response(OrderStatus.REJECTED), response(OrderStatus.PREPARING));

        assertThat(service.decline(ORDER_ID, PATIENT_ID).status()).isEqualTo(OrderStatus.REJECTED);
        assertThatThrownBy(() -> service.decline(ORDER_ID, PATIENT_ID))
                .satisfies(thrown -> assertApiError(thrown, HttpStatus.CONFLICT, "INVALID_ORDER_STATE"));
    }
}
