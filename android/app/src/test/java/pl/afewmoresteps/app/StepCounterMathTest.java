package pl.afewmoresteps.app;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class StepCounterMathTest {
    @Test public void firstInstallOnlyEstablishesHardwareBaseline() {
        assertEquals(0L, StepCounterMath.counterDelta(false, -1L, 24000L, -1L, 12L, 0L, -1L));
    }

    @Test public void sameBootRestartRecoversStepsSinceLastSavedSample() {
        assertEquals(137L, StepCounterMath.counterDelta(true, 1000L, 1137L, 12L, 12L, 0L, -1L));
    }

    @Test public void largeBatchedDeltasAreNotArbitrarilyDiscarded() {
        assertEquals(1876L, StepCounterMath.counterDelta(true, 1500L, 3376L, 12L, 12L, 0L, -1L));
    }

    @Test public void detectorFallbackIsSubtractedWhenHardwareCounterCatchesUp() {
        assertEquals(7L, StepCounterMath.counterDelta(true, 100L, 112L, 12L, 12L, 5L, 12L));
    }

    @Test public void stepsFromPreviousBootAreNotSubtractedFromNewBoot() {
        assertEquals(36L, StepCounterMath.counterDelta(true, 8400L, 36L, 12L, 13L, 9L, 12L));
    }

    @Test public void fallbackFromCurrentBootIsReconciledAfterRebootSample() {
        assertEquals(31L, StepCounterMath.counterDelta(true, 8400L, 36L, 12L, 13L, 5L, 13L));
    }

    @Test public void resetOrCounterWrapDoesNotCreateNegativeDelta() {
        assertEquals(0L, StepCounterMath.counterDelta(true, 400L, 390L, 12L, 12L, 500L, 12L));
    }

    @Test public void missingBootMetadataStillUsesMonotonicCounter() {
        assertEquals(25L, StepCounterMath.counterDelta(true, 200L, 225L, -1L, -1L, 0L, -1L));
    }
}
