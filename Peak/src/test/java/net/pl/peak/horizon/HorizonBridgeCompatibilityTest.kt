package net.pl.peak.horizon

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonBridgeCompatibilityTest {
    @Test
    fun peakFacadePreservesEveryBundledJniMethodSignature() {
        val legacy = com.wanderstest3.pojarush.horizon.HorizonBridge::class.java
        val facade = HorizonBridge::class.java
        val natives = legacy.declaredMethods.filter { Modifier.isNative(it.modifiers) }
        assertEquals(16, natives.size)
        natives.forEach { native ->
            val method = facade.getDeclaredMethod(native.name, *native.parameterTypes)
            assertEquals(native.returnType, method.returnType)
            assertTrue(Modifier.isStatic(method.modifiers))
            assertFalse(Modifier.isNative(method.modifiers))
        }
    }
}
