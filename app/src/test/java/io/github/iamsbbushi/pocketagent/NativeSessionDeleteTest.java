package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeSessionDeleteTest {
    @Test public void exactMissingTargetCanBeRetriedAfterPartialDeletion() {
        assertTrue(NativeSessionDelete.alreadyAbsent("Session not found: ses_target1234\n","ses_target1234"));
        assertTrue(NativeSessionDelete.alreadyAbsent("\u001b[91mError: Session not found: ses_target1234\u001b[0m\n","ses_target1234"));
    }
    @Test public void unrelatedOrAmbiguousErrorsRemainFailures() {
        assertFalse(NativeSessionDelete.alreadyAbsent("Error: Session not found: ses_other1234","ses_target1234"));
        assertFalse(NativeSessionDelete.alreadyAbsent("Error: database is locked","ses_target1234"));
        assertFalse(NativeSessionDelete.alreadyAbsent("Error: Session not found: ses_target1234_extra","ses_target1234"));
        assertFalse(NativeSessionDelete.alreadyAbsent("log: Session not found: ses_target1234","ses_target1234"));
    }
}
