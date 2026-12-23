package com.goreecloud.mobilecommander.core;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Pure local admission contract for read-only device diagnostics.
 * Inputs must originate from independently authenticated adapters.
 * This class does not authenticate callers, persist grants, or execute actions.
 */
public final class DiagnosticPolicy {
    private DiagnosticPolicy() {}

    public enum Capability { BATTERY_STATUS, STORAGE_SUMMARY, DEVICE_INFO, BACKGROUND_LIMITS }
    public enum Decision {
        ALLOW, INVALID_REQUEST, DEVICE_MISMATCH, PRINCIPAL_MISMATCH,
        GRANT_REVOKED, NOT_YET_VALID, EXPIRED, SCOPE_DENIED, LOCAL_ACCESS_DISABLED
    }

    public static final class Grant {
        private final String deviceId;
        private final String principalId;
        private final Set<Capability> capabilities;
        private final Instant validFrom;
        private final Instant expiresAt;
        private final boolean revoked;

        public Grant(String deviceId, String principalId, Set<Capability> capabilities,
                     Instant validFrom, Instant expiresAt, boolean revoked) {
            this.deviceId = checkedId(deviceId);
            this.principalId = checkedId(principalId);
            Objects.requireNonNull(capabilities, "capabilities");
            EnumSet<Capability> copy = EnumSet.noneOf(Capability.class);
            copy.addAll(capabilities);
            this.capabilities = Collections.unmodifiableSet(copy);
            this.validFrom = Objects.requireNonNull(validFrom, "validFrom");
            this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
            if (!validFrom.isBefore(expiresAt)) {
                throw new IllegalArgumentException("invalid grant interval");
            }
            this.revoked = revoked;
        }
    }

    public static final class Request {
        private final String deviceId;
        private final String principalId;
        private final Capability capability;

        public Request(String deviceId, String principalId, Capability capability) {
            this.deviceId = checkedId(deviceId);
            this.principalId = checkedId(principalId);
            this.capability = Objects.requireNonNull(capability, "capability");
        }
    }

    /**
     * Evaluate at the execution boundary using trusted local time and a fresh
     * owner-controlled access flag and grant. Never cache a positive decision.
     */
    public static Decision evaluate(Request request, Grant grant, String localDeviceId,
                                    Instant now, boolean localAccessEnabled) {
        if (request == null || grant == null || !validId(localDeviceId) || now == null) {
            return Decision.INVALID_REQUEST;
        }
        if (!localAccessEnabled) return Decision.LOCAL_ACCESS_DISABLED;
        if (!localDeviceId.equals(request.deviceId) ||
                !localDeviceId.equals(grant.deviceId)) return Decision.DEVICE_MISMATCH;
        if (!grant.principalId.equals(request.principalId)) return Decision.PRINCIPAL_MISMATCH;
        if (grant.revoked) return Decision.GRANT_REVOKED;
        if (now.isBefore(grant.validFrom)) return Decision.NOT_YET_VALID;
        if (!now.isBefore(grant.expiresAt)) return Decision.EXPIRED;
        if (!grant.capabilities.contains(request.capability)) return Decision.SCOPE_DENIED;
        return Decision.ALLOW;
    }

    private static boolean validId(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    }

    private static String checkedId(String value) {
        if (!validId(value)) throw new IllegalArgumentException("invalid opaque identifier");
        return value;
    }
}
