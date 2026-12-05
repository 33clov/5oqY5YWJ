package top.xvii.zheguang.processing

import org.junit.Assert.*
import org.junit.Test
import top.xvii.zheguang.ffmpeg.CommandExecutionGate

class CommandExecutionGateTest {
    @Test fun exclusivityAndRepeatedReleaseNeverUnlockAnotherOwner() {
        val first = requireNotNull(CommandExecutionGate.tryAcquire())
        try { assertNull(CommandExecutionGate.tryAcquire()) } finally { first.close() }
        val second = requireNotNull(CommandExecutionGate.tryAcquire())
        try {
            first.close()
            assertNull(CommandExecutionGate.tryAcquire())
        } finally { second.close() }
        requireNotNull(CommandExecutionGate.tryAcquire()).close()
    }
}
