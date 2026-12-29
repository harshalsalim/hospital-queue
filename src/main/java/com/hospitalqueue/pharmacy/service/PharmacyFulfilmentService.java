package com.hospitalqueue.pharmacy.service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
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
 * What happens to an order after the patient sent it: the pharmacy answers, the patient accepts a partial answer or
 * declines, and the pharmacy prepares and hands over.
 *
 * <pre>
 * SENT ──pharmacy answers──> ACCEPTED ──preparing──> PREPARING ──ready──> READY ──collected──> COLLECTED
 *   │                           ▲
 *   ├──────────────────────> PARTIAL ──patient accepts──┘
 *   └──> REJECTED  (pharmacy has nothing, or the patient declines from SENT, PARTIAL or ACCEPTED)
 * </pre>
 *
 * <p>Every change is one atomic conditional UPDATE, so two people acting on the same order cannot both succeed and no step can
 * be applied out of order. Repeating a step the order already went through returns the order unchanged; a step that does
 * not fit the order's state is refused with {@code INVALID_ORDER_STATE}. The pharmacy's answer is applied in ONE
 * transaction: the order's status and every medicine line change together or not at all.
 *
 * <p>A partial order is not prepared until the patient accepts it: the pharmacy cannot start preparing from PARTIAL.
 */
@Service
public class PharmacyFulfilmentService {

    private final PharmacyOrderRepository orderRepository;
    private final PharmacyOrderItemRepository itemRepository;
    private final PharmacyOrderService orderService;
    private final TransactionTemplate transactionTemplate;

    public PharmacyFulfilmentService(PharmacyOrderRepository orderRepository,
                                     PharmacyOrderItemRepository itemRepository,
                                     PharmacyOrderService orderService,
                                     TransactionTemplate transactionTemplate) {
        this.orderRepository = orderRepository;
        this.itemRepository = itemRepository;
        this.orderService = orderService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * The pharmacy answers a SENT order with how much of each medicine it can supply.
     *
     * @param orderId the order
     * @param answers one answer for EVERY medicine line of the order
     * @return the order after the answer, with its new status and quantities
     * @throws ApiException 404 unknown order; 409 {@code ORDER_ALREADY_ANSWERED}; 400 {@code INCOMPLETE_ANSWER},
     *                      {@code UNKNOWN_ORDER_ITEM}, {@code DUPLICATE_ORDER_ITEM} or {@code INVALID_QUANTITY}
     */
    public PharmacyOrderResponse respond(UUID orderId, List<ItemAnswerRequest> answers) {
        PharmacyOrder order = find(orderId);
        if (order.getStatus() != OrderStatus.SENT) {
            throw alreadyAnswered();
        }
        List<PharmacyOrderItem> lines = itemRepository.findByPharmacyOrderIdIn(List.of(orderId));
        OrderStatus outcome = validateAndDecide(lines, answers);

        transactionTemplate.executeWithoutResult(status -> {
            if (orderRepository.answer(orderId, outcome.name()) != 1) {
                // Someone else answered (or the patient declined) between our check and now: change nothing.
                throw alreadyAnswered();
            }
            for (ItemAnswerRequest answer : answers) {
                itemRepository.setAvailable(answer.orderItemId(), orderId, answer.quantityAvailable());
            }
        });
        return orderService.get(orderId);
    }

    /**
     * The patient accepts what the pharmacy can supply of a PARTIAL order, so it can be prepared.
     *
     * @param orderId   the order
     * @param patientId the patient; must be the order's patient
     * @return the order (already ACCEPTED is fine and changes nothing)
     * @throws ApiException 404 unknown order; 403 {@code ORDER_NOT_YOURS}; 409 {@code INVALID_ORDER_STATE}
     */
    public PharmacyOrderResponse acceptPartial(UUID orderId, UUID patientId) {
        requireOwner(orderId, patientId);
        return move(orderId, OrderStatus.PARTIAL, OrderStatus.ACCEPTED, "accepted");
    }

    /**
     * The patient declines an order that the pharmacy has not started preparing, which frees the prescription to be sent to
     * another pharmacy.
     *
     * @param orderId   the order
     * @param patientId the patient; must be the order's patient
     * @return the order (already REJECTED is fine and changes nothing)
     * @throws ApiException 404 unknown order; 403 {@code ORDER_NOT_YOURS}; 409 {@code INVALID_ORDER_STATE}
     */
    public PharmacyOrderResponse decline(UUID orderId, UUID patientId) {
        requireOwner(orderId, patientId);
        int changed = transactionTemplate.execute(status -> orderRepository.decline(orderId));
        return afterChange(orderId, changed, OrderStatus.REJECTED, "declined");
    }

    /**
     * The pharmacy starts preparing an ACCEPTED order.
     *
     * @param orderId the order
     * @return the order (already PREPARING is fine and changes nothing)
     * @throws ApiException 404 unknown order; 409 {@code INVALID_ORDER_STATE}
     */
    public PharmacyOrderResponse startPreparing(UUID orderId) {
        return move(orderId, OrderStatus.ACCEPTED, OrderStatus.PREPARING, "prepared");
    }

    /**
     * The pharmacy marks a PREPARING order as ready to collect.
     *
     * @param orderId the order
     * @return the order (already READY is fine and changes nothing)
     * @throws ApiException 404 unknown order; 409 {@code INVALID_ORDER_STATE}
     */
    public PharmacyOrderResponse markReady(UUID orderId) {
        return move(orderId, OrderStatus.PREPARING, OrderStatus.READY, "marked ready");
    }

    /**
     * The pharmacy marks a READY order as collected by the patient.
     *
     * @param orderId the order
     * @return the order (already COLLECTED is fine and changes nothing)
     * @throws ApiException 404 unknown order; 409 {@code INVALID_ORDER_STATE}
     */
    public PharmacyOrderResponse markCollected(UUID orderId) {
        return move(orderId, OrderStatus.READY, OrderStatus.COLLECTED, "collected");
    }

    private PharmacyOrderResponse move(UUID orderId, OrderStatus from, OrderStatus to, String action) {
        int changed = transactionTemplate.execute(status -> orderRepository.move(orderId, from.name(), to.name()));
        return afterChange(orderId, changed, to, action);
    }

    /** Success when this call changed the order, or when it was already in the wanted state (a repeated request). */
    private PharmacyOrderResponse afterChange(UUID orderId, int changed, OrderStatus target, String action) {
        PharmacyOrderResponse order = orderService.get(orderId);
        if (changed == 1 || order.status() == target) {
            return order;
        }
        throw ApiException.conflict("INVALID_ORDER_STATE", "An order that is " + order.status() + " cannot be " + action);
    }

    private void requireOwner(UUID orderId, UUID patientId) {
        PharmacyOrder order = find(orderId);
        if (!order.getPatientId().equals(patientId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ORDER_NOT_YOURS", "This order belongs to another patient");
        }
    }

    private PharmacyOrder find(UUID orderId) {
        return orderRepository.findById(orderId).orElseThrow(() -> ApiException.notFound("Pharmacy order", orderId));
    }

    /** Checks the answer covers every line exactly once with sensible quantities, and works out the resulting status. */
    private OrderStatus validateAndDecide(List<PharmacyOrderItem> lines, List<ItemAnswerRequest> answers) {
        Map<UUID, PharmacyOrderItem> linesById = lines.stream()
                .collect(Collectors.toMap(PharmacyOrderItem::getId, Function.identity()));

        Set<UUID> answered = new HashSet<>();
        boolean everythingAvailable = true;
        boolean nothingAvailable = true;
        for (ItemAnswerRequest answer : answers) {
            PharmacyOrderItem line = linesById.get(answer.orderItemId());
            if (line == null) {
                throw ApiException.badRequest("UNKNOWN_ORDER_ITEM", "An answered line does not belong to this order");
            }
            if (!answered.add(line.getId())) {
                throw ApiException.badRequest("DUPLICATE_ORDER_ITEM", "A line was answered more than once");
            }
            int available = answer.quantityAvailable();
            if (available < 0 || available > line.getQuantityRequested()) {
                throw ApiException.badRequest("INVALID_QUANTITY",
                        "The available quantity must be between 0 and the quantity requested");
            }
            everythingAvailable &= available == line.getQuantityRequested();
            nothingAvailable &= available == 0;
        }
        if (answered.size() != linesById.size()) {
            throw ApiException.badRequest("INCOMPLETE_ANSWER", "Every medicine line of the order must be answered");
        }
        if (everythingAvailable) {
            return OrderStatus.ACCEPTED;
        }
        return nothingAvailable ? OrderStatus.REJECTED : OrderStatus.PARTIAL;
    }

    private static ApiException alreadyAnswered() {
        return ApiException.conflict("ORDER_ALREADY_ANSWERED", "This order was already answered");
    }
}
