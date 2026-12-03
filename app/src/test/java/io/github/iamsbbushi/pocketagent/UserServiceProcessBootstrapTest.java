package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import static org.junit.Assert.*;

public final class UserServiceProcessBootstrapTest {
    @Test public void initializeOnlyUnboundShellOrRoot() {
        assertTrue(UserServiceProcessBootstrap.shouldInitialize(2000, null));
        assertTrue(UserServiceProcessBootstrap.shouldInitialize(0, null));
    }

    @Test public void neverChangeOrdinaryOrSystemAppProcess() {
        for (int uid : new int[]{1000, 10243, 100243, -1})
            assertFalse(UserServiceProcessBootstrap.shouldInitialize(uid, null));
    }

    @Test public void neverReplaceAnExistingProcessName() {
        assertFalse(UserServiceProcessBootstrap.shouldInitialize(2000, "existing:service"));
        assertFalse(UserServiceProcessBootstrap.shouldInitialize(0, "existing:service"));
    }

    @Test public void ordinaryAppDoesNotEvenReflectOnFramework() throws Exception {
        // Works on a plain JVM: reflection must be skipped for ordinary app UIDs.
        UserServiceProcessBootstrap.initialize(10243, null, "test.app", null);
        UserServiceProcessBootstrap.initialize(2000, "existing:service", "test.app", null);
    }

    @Test(expected = IllegalArgumentException.class) public void neverCreateIncompleteBinding() throws Exception {
        UserServiceProcessBootstrap.initialize(2000, null, "test.app", null);
    }
}
