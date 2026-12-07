package dev.kaizen.kztier;

public enum Tier {
    UNRANKED,
    LT5,
    LT4,
    LT3,
    LT2,
    LT1,
    HT5,
    HT4,
    HT3,
    HT2,
    HT1;

    public static Tier fromPoints(int points, TierService tiers) {
        Tier result = UNRANKED;
        for (Tier tier : values()) {
            if (tier != UNRANKED && points >= tiers.requirement(tier)) {
                result = tier;
            }
        }
        return result;
    }
}
