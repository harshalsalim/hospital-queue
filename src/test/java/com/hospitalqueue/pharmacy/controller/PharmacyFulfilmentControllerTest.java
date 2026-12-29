package com.hospitalqueue.pharmacy.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.common.exception.GlobalExceptionHandler;
import com.hospitalqueue.pharmacy.dto.ItemAnswerRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.service.PharmacyFulfilmentService;

/**
 * API tests for {@link PharmacyFulfilmentController} together with {@link GlobalExceptionHandler}.
 * The service is faked and no Spring context starts, so these run in milliseconds.
 */
@ExtendWith(MockitoExtension.class)
class PharmacyFulfilmentControllerTest {

    private static final UUID ORDER_ID = UUID.randomUUID();
    private static final UUID PATIENT_ID = UUID.randomUUID();
    private static final UUID LINE_ID = UUID.randomUUID();
    private static final String PATIENT_BODY = "{\"patientId\":\"" + PATIENT_ID + "\"}";

    @Mock
    private PharmacyFulfilmentService fulfilmentService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new PharmacyFulfilmentController(fulfilmentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static PharmacyOrderResponse order(OrderStatus status) {
        return new PharmacyOrderResponse(ORDER_ID, UUID.randomUUID(), PATIENT_ID, UUID.randomUUID(), UUID.randomUUID(), status,
                Instant.parse("2026-11-12T06:00:00Z"), "Kerala Medical Council", "KMC12345",
                Instant.parse("2026-11-12T05:00:00Z"), List.of());
    }

    private static String answerBody(String items) {
        return "{\"items\":[" + items + "]}";
    }

    // ---- respond ----

    @Test
    void respond_returns200WithTheAnsweredOrder() throws Exception {
        when(fulfilmentService.respond(eq(ORDER_ID), any())).thenReturn(order(OrderStatus.PARTIAL));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON)
                        .content(answerBody("{\"orderItemId\":\"" + LINE_ID + "\",\"quantityAvailable\":4}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PARTIAL"));

        verify(fulfilmentService).respond(ORDER_ID, List.of(new ItemAnswerRequest(LINE_ID, 4)));
    }

    @Test
    void respond_withoutItemsReturns400() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.items").exists());
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(answerBody("")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.items").exists());

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void respond_anItemWithMissingFieldsReturns400WithAMessagePerField() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON)
                        .content(answerBody("{}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['items[0].orderItemId']").exists())
                .andExpect(jsonPath("$.details['items[0].quantityAvailable']").exists());

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void respond_aNegativeOrOversizedQuantityReturns400() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON)
                        .content(answerBody("{\"orderItemId\":\"" + LINE_ID + "\",\"quantityAvailable\":-1}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['items[0].quantityAvailable']").exists());
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON)
                        .content(answerBody("{\"orderItemId\":\"" + LINE_ID + "\",\"quantityAvailable\":1001}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details['items[0].quantityAvailable']").exists());

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void respond_moreThanFiftyItemsReturns400() throws Exception {
        String item = "{\"orderItemId\":\"" + LINE_ID + "\",\"quantityAvailable\":1}";

        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON)
                        .content(answerBody(String.join(",", Collections.nCopies(51, item)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.items").exists());

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void respond_withMalformedJsonOrABadOrderIdReturns400() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content("{oops"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mockMvc.perform(post("/api/pharmacy-orders/abc/respond").contentType(MediaType.APPLICATION_JSON)
                        .content(answerBody("{\"orderItemId\":\"" + LINE_ID + "\",\"quantityAvailable\":1}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAMETER"));

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void respond_theServicesRefusalsKeepTheirStatusAndCode() throws Exception {
        String body = answerBody("{\"orderItemId\":\"" + LINE_ID + "\",\"quantityAvailable\":1}");
        when(fulfilmentService.respond(eq(ORDER_ID), any()))
                .thenThrow(ApiException.badRequest("INCOMPLETE_ANSWER", "Every medicine line of the order must be answered"))
                .thenThrow(ApiException.conflict("ORDER_ALREADY_ANSWERED", "This order was already answered"))
                .thenThrow(ApiException.notFound("Pharmacy order", ORDER_ID));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INCOMPLETE_ANSWER"));
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_ALREADY_ANSWERED"));
        mockMvc.perform(post("/api/pharmacy-orders/{id}/respond", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
    }

    // ---- patient actions ----

    @Test
    void accept_returns200WithTheAcceptedOrder() throws Exception {
        when(fulfilmentService.acceptPartial(ORDER_ID, PATIENT_ID)).thenReturn(order(OrderStatus.ACCEPTED));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/accept", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(PATIENT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    void decline_returns200WithTheRejectedOrder() throws Exception {
        when(fulfilmentService.decline(ORDER_ID, PATIENT_ID)).thenReturn(order(OrderStatus.REJECTED));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/decline", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(PATIENT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    void patientActions_withoutAPatientIdReturn400() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders/{id}/accept", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.patientId").exists());
        mockMvc.perform(post("/api/pharmacy-orders/{id}/decline", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.patientId").exists());

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void patientActions_forAnotherPatientsOrderReturn403() throws Exception {
        when(fulfilmentService.decline(ORDER_ID, PATIENT_ID))
                .thenThrow(new ApiException(HttpStatus.FORBIDDEN, "ORDER_NOT_YOURS", "This order belongs to another patient"));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/decline", ORDER_ID).contentType(MediaType.APPLICATION_JSON).content(PATIENT_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_YOURS"));
    }

    // ---- pharmacy steps ----

    @Test
    void preparingReadyAndCollected_return200WithTheOrderAfterTheStep() throws Exception {
        when(fulfilmentService.startPreparing(ORDER_ID)).thenReturn(order(OrderStatus.PREPARING));
        when(fulfilmentService.markReady(ORDER_ID)).thenReturn(order(OrderStatus.READY));
        when(fulfilmentService.markCollected(ORDER_ID)).thenReturn(order(OrderStatus.COLLECTED));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/preparing", ORDER_ID))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PREPARING"));
        mockMvc.perform(post("/api/pharmacy-orders/{id}/ready", ORDER_ID))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        mockMvc.perform(post("/api/pharmacy-orders/{id}/collected", ORDER_ID))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COLLECTED"));
    }

    @Test
    void aStepThatDoesNotFitTheOrdersStateReturns409() throws Exception {
        when(fulfilmentService.markReady(ORDER_ID))
                .thenThrow(ApiException.conflict("INVALID_ORDER_STATE", "An order that is SENT cannot be marked ready"));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/ready", ORDER_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_ORDER_STATE"));
    }

    @Test
    void aStepOnAnUnknownOrderReturns404AndABadIdReturns400() throws Exception {
        when(fulfilmentService.startPreparing(ORDER_ID)).thenThrow(ApiException.notFound("Pharmacy order", ORDER_ID));

        mockMvc.perform(post("/api/pharmacy-orders/{id}/preparing", ORDER_ID)).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/pharmacy-orders/abc/collected"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAMETER"));
    }
}
