package com.hospitalqueue.common.config;

/** Names of all Redis caches, in one place so services and CacheConfig always agree. */
public final class CacheNames {

    /** Hospital list pages and single hospitals. */
    public static final String HOSPITALS = "hospitals";

    /** The full specialty list. */
    public static final String SPECIALTIES = "specialties";

    /** Doctor discovery pages and single doctors. */
    public static final String DOCTORS = "doctors";

    /** Live queue snapshot of a session; lives for only a few seconds and is cleared on every queue change. */
    public static final String QUEUE = "queue";

    /** Pharmacy directory pages and single pharmacies. */
    public static final String PHARMACIES = "pharmacies";

    /** Version tokens of cache families, see {@link CacheVersions}. */
    public static final String VERSIONS = "cache-versions";

    private CacheNames() {
    }
}
