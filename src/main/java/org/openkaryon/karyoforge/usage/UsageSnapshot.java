package org.openkaryon.karyoforge.usage;

/** A draft token is local to one preference service and invalidated by every load or accepted edit. */
public record UsageSnapshot(long revision, int version, boolean readable, boolean projectOverride,
                            UsageSelection selection, Onboarding onboarding, boolean migrationReviewed) {
    public enum Onboarding { PENDING, COMPLETED, DISMISSED }
}
