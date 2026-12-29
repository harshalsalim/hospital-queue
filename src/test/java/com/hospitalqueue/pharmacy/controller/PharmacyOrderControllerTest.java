package com.hospitalqueue.pharmacy.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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

import com.hospitalqueue.common.dto.PageResponse;
import com.hospitalqueue.common.exception.ApiException;
import com.hospitalqueue.common.exception.GlobalExceptionHandler;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse.OrderItem;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderSummaryResponse;
import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService;
import com.hospitalqueue.pharmacy.service.PharmacyOrderService.CreateResult;

/**
 * API tests for {@link PharmacyOrderController} together with {@link GlobalExceptionHandler}.
 * The service is faked and no Spring context starts, so these run in milliseconds.
 */
@ExtendWith(MockitoExtension.class)
class PharmacyOrderControllerTest {

    private static final UUID PATIENT_ID = UUID.randomUUID();
    private static final UUID PRESCRIPTION_ID = UUID.randomUUID();
    private static final UUID PHARMACY_ID = UUID.randomUUID();
    private static final UUID ORDER_ID = UUID.randomUUID();
    private static final String VALID_BODY = "{\"patientId\":\"" + PATIENT_ID + "\",\"prescriptionId\":\"" + PRESCRIPTION_ID
            + "\",\"pharmacyId\":\"" + PHARMACY_ID + "\"}";

    @Mock
    private PharmacyOrderService pharmacyOrderService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new PharmacyOrderController(pharmacyOrderService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static PharmacyOrderResponse order() {
        return new PharmacyOrderResponse(ORDER_ID, UUID.randomUUID(), PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID,
                OrderStatus.SENT, Instant.parse("2026-11-12T06:00:00Z"), "Kerala Medical Council", "KMC12345",
                Instant.parse("2026-11-12T05:00:00Z"),
                List.of(new OrderItem(UUID.randomUUID(), UUID.randomUUID(), "Paracetamol 500mg", "1 tablet twice a day", 5, 10, null)));
    }

    private static PharmacyOrderSummaryResponse summary() {
        return new PharmacyOrderSummaryResponse(ORDER_ID, PRESCRIPTION_ID, PHARMACY_ID, OrderStatus.SENT, 2,
                Instant.parse("2026-11-12T06:00:00Z"));
    }

    private static PageResponse<PharmacyOrderSummaryResponse> emptyPage() {
        return new PageResponse<>(List.of(), 0, 20, 0, 0);
    }

    // ---- POST /api/pharmacy-orders ----

    @Test
    void create_aNewOrderReturns201WithTheMedicines() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID)).thenReturn(new CreateResult(order(), true));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.items[0].medicineName").value("Paracetamol 500mg"))
                .andExpect(jsonPath("$.items[0].quantityRequested").value(10))
                .andExpect(jsonPath("$.items[0].quantityAvailable").value((Object) null));
    }

    @Test
    void create_aPrescriptionAlreadyWithThisPharmacyReturns200WithTheExistingOrder() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID)).thenReturn(new CreateResult(order(), false));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ORDER_ID.toString()));
    }

    @Test
    void create_withMissingIdsReturns400WithAMessagePerField() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.patientId").exists())
                .andExpect(jsonPath("$.details.prescriptionId").exists())
                .andExpect(jsonPath("$.details.pharmacyId").exists());

        verifyNoInteractions(pharmacyOrderService);
    }

    @Test
    void create_withAnIdThatIsNotAUuidReturns400() throws Exception {
        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"patientId\":\"abc\",\"prescriptionId\":\"" + PRESCRIPTION_ID + "\",\"pharmacyId\":\"" + PHARMACY_ID + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));

        verifyNoInteractions(pharmacyOrderService);
    }

    @Test
    void create_aPrescriptionOfAnotherPatientReturns403() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID)).thenThrow(
                new ApiException(HttpStatus.FORBIDDEN, "PRESCRIPTION_NOT_YOURS", "This prescription belongs to another patient"));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PRESCRIPTION_NOT_YOURS"));
    }

    @Test
    void create_aPrescriptionWithoutMedicinesReturns400() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .thenThrow(ApiException.badRequest("NOTHING_TO_DISPENSE", "This prescription has no medicines to send to a pharmacy"));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOTHING_TO_DISPENSE"));
    }

    @Test
    void create_unknownPrescriptionOrPharmacyReturns404() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID))
                .thenThrow(ApiException.notFound("Pharmacy", PHARMACY_ID));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void create_aPharmacyThatIsNotAvailableReturns409() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID)).thenThrow(
                ApiException.conflict("PHARMACY_NOT_AVAILABLE", "This pharmacy is not available for this prescription"));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHARMACY_NOT_AVAILABLE"));
    }

    @Test
    void create_aPrescriptionAlreadyWithAnotherPharmacyReturns409() throws Exception {
        when(pharmacyOrderService.create(PATIENT_ID, PRESCRIPTION_ID, PHARMACY_ID)).thenThrow(
                ApiException.conflict("PRESCRIPTION_ALREADY_SENT", "This prescription is already with another pharmacy"));

        mockMvc.perform(post("/api/pharmacy-orders").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRESCRIPTION_ALREADY_SENT"));
    }

    // ---- GET /api/pharmacy-orders/{id} ----

    @Test
    void get_returns200WithTheOrder() throws Exception {
        when(pharmacyOrderService.get(ORDER_ID)).thenReturn(order());

        mockMvc.perform(get("/api/pharmacy-orders/{id}", ORDER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.doctorRegistrationNumber").value("KMC12345"))
                .andExpect(jsonPath("$.items[0].dosage").value("1 tablet twice a day"));
    }

    @Test
    void get_unknownIdReturns404() throws Exception {
        when(pharmacyOrderService.get(ORDER_ID)).thenThrow(ApiException.notFound("Pharmacy order", ORDER_ID));

        mockMvc.perform(get("/api/pharmacy-orders/{id}", ORDER_ID))
                .andExpect(status().isNotFound());
    }

    @Test
    void get_withAnIdThatIsNotAUuidReturns400() throws Exception {
        mockMvc.perform(get("/api/pharmacy-orders/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAMETER"));

        verifyNoInteractions(pharmacyOrderService);
    }

    // ---- GET /api/patients/{patientId}/pharmacy-orders ----

    @Test
    void listForPatient_returnsSummariesWithoutMedicineNames() throws Exception {
        when(pharmacyOrderService.listForPatient(PATIENT_ID)).thenReturn(List.of(summary()));

        mockMvc.perform(get("/api/patients/{id}/pharmacy-orders", PATIENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$[0].itemCount").value(2))
                .andExpect(jsonPath("$[0].items").doesNotExist());
    }

    @Test
    void listForPatient_unknownPatientReturns404() throws Exception {
        when(pharmacyOrderService.listForPatient(PATIENT_ID)).thenThrow(ApiException.notFound("Patient", PATIENT_ID));

        mockMvc.perform(get("/api/patients/{id}/pharmacy-orders", PATIENT_ID))
                .andExpect(status().isNotFound());
    }

    // ---- GET /api/pharmacies/{pharmacyId}/orders ----

    @Test
    void listForPharmacy_defaultsToAllStatusesPageZeroWithTwentyItems() throws Exception {
        when(pharmacyOrderService.listForPharmacy(PHARMACY_ID, null, 0, 20)).thenReturn(emptyPage());

        mockMvc.perform(get("/api/pharmacies/{id}/orders", PHARMACY_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        verify(pharmacyOrderService).listForPharmacy(PHARMACY_ID, null, 0, 20);
    }

    @Test
    void listForPharmacy_passesTheStatusFilter() throws Exception {
        when(pharmacyOrderService.listForPharmacy(PHARMACY_ID, OrderStatus.READY, 0, 20)).thenReturn(emptyPage());

        mockMvc.perform(get("/api/pharmacies/{id}/orders", PHARMACY_ID).param("status", "READY"))
                .andExpect(status().isOk());

        verify(pharmacyOrderService).listForPharmacy(PHARMACY_ID, OrderStatus.READY, 0, 20);
    }

    @Test
    void listForPharmacy_clampsANegativePageAndAnOversizedPageSize() throws Exception {
        when(pharmacyOrderService.listForPharmacy(PHARMACY_ID, null, 0, PharmacyOrderController.MAX_PAGE_SIZE))
                .thenReturn(emptyPage());

        mockMvc.perform(get("/api/pharmacies/{id}/orders", PHARMACY_ID).param("page", "-2").param("size", "9999"))
                .andExpect(status().isOk());

        verify(pharmacyOrderService).listForPharmacy(PHARMACY_ID, null, 0, PharmacyOrderController.MAX_PAGE_SIZE);
    }

    @Test
    void listForPharmacy_anUnknownStatusReturns400() throws Exception {
        mockMvc.perform(get("/api/pharmacies/{id}/orders", PHARMACY_ID).param("status", "WRONG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAMETER"));

        verifyNoInteractions(pharmacyOrderService);
    }

    @Test
    void listForPharmacy_unknownPharmacyReturns404() throws Exception {
        when(pharmacyOrderService.listForPharmacy(PHARMACY_ID, null, 0, 20)).thenThrow(ApiException.notFound("Pharmacy", PHARMACY_ID));

        mockMvc.perform(get("/api/pharmacies/{id}/orders", PHARMACY_ID))
                .andExpect(status().isNotFound());
    }
}
