package com.hospitalqueue.pharmacy.entity;

/**
 * Lifecycle of a pharmacy order. Matches the check constraint on pharmacy_order.status.
 *
 * <p>SENT, then the pharmacy answers with ACCEPTED (everything available), PARTIAL (some medicines missing) or REJECTED
 * (nothing available); then PREPARING, READY and COLLECTED. Only REJECTED frees the prescription to be sent to another
 * pharmacy.
 */
public enum OrderStatus {

    /** The patient sent the prescription; the pharmacy has not answered yet. */
    SENT,

    /** The pharmacy can supply every medicine. */
    ACCEPTED,

    /** The pharmacy can supply only some of the medicines. */
    PARTIAL,

    /** The pharmacy cannot supply the prescription, or the patient declined. The prescription is free again. */
    REJECTED,

    /** The pharmacy is preparing the medicines. */
    PREPARING,

    /** The medicines are ready to collect. */
    READY,

    /** The patient collected the medicines. */
    COLLECTED
}
