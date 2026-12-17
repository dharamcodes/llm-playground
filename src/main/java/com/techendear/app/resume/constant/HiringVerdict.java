package com.techendear.app.resume.constant;

public enum HiringVerdict {
    STRONG_HIRE_SIGNAL,
    SHORTLIST,
    NEEDS_REVISION,
    REJECT_LIKELY;

    public static HiringVerdict fromScore(int overallScore) {
        if (overallScore >= 85) {
            return STRONG_HIRE_SIGNAL;
        }
        if (overallScore >= 70) {
            return SHORTLIST;
        }
        if (overallScore >= 55) {
            return NEEDS_REVISION;
        }
        return REJECT_LIKELY;
    }
}
