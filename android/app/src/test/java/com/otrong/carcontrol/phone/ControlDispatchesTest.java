package com.otrong.carcontrol.phone;

import org.junit.Test;

import static com.otrong.carcontrol.phone.ControlDispatches.Block.ALL;
import static com.otrong.carcontrol.phone.ControlDispatches.Block.FUNCTION;
import static com.otrong.carcontrol.phone.ControlDispatches.Block.NONE;
import static com.otrong.carcontrol.phone.ControlDispatches.function;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class ControlDispatchesTest {
    @Test public void waitsForEachIndependentFunctionSeparately() {
        ControlDispatches<Object> commands = new ControlDispatches<>();
        Object climate = new Object();
        Object find = new Object();
        commands.add(function(CarAction.CLIMATE), climate, false);
        assertEquals(NONE, commands.block(function(CarAction.FIND), false));
        commands.add(function(CarAction.FIND), find, false);

        assertEquals(NONE, commands.block(null, false));
        assertEquals(FUNCTION, commands.block(function(CarAction.CLIMATE), false));
        assertEquals(FUNCTION, commands.block(function(CarAction.FIND), false));
        assertTrue(commands.remove(function(CarAction.CLIMATE), climate));
        assertEquals(NONE, commands.block(function(CarAction.CLIMATE), false));
        assertEquals(FUNCTION, commands.block(function(CarAction.FIND), false));
    }

    @Test public void groupsWindowAndTemperatureVariantsByFunction() {
        ControlDispatches<Object> commands = new ControlDispatches<>();
        commands.add(function(CarAction.WINDOW_VENT), new Object(), false);
        commands.add(function(CarAction.HEAT), new Object(), false);

        assertEquals(FUNCTION, commands.block(function(CarAction.WINDOW_OPEN), false));
        assertEquals(FUNCTION, commands.block(function(CarAction.CLIMATE), false));
        assertEquals(FUNCTION, commands.block(function(CarAction.COOL), false));
        assertEquals(NONE, commands.block(function(CarAction.FIND), false));
        assertThrows(IllegalStateException.class, () -> commands.add(function(CarAction.WINDOW_OPEN), new Object(), false));
    }

    @Test public void lynkFunctionsFollowRecognizedControlsAcrossDifferentSlots() {
        var heat = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 3, "fr_kjck", "icon",
                "快速升温", "", null, LynkWidgetIcons.Kind.HEAT, 2);
        var cooling = new BrandAdapter.Control(null, "加载中", "loading", "快降温");
        var find = new BrandAdapter.Control(null, "加载中", "loading", "寻车");
        String heatingFunction = function(CarAction.LYNK_KJCK, new BrandAdapter.Control(heat, ""));

        ControlDispatches<Object> commands = new ControlDispatches<>();
        commands.add(heatingFunction, new Object(), false);
        assertEquals(FUNCTION, commands.block(function(CarAction.LYNK_CCQK, cooling), false));
        assertEquals(NONE, commands.block(function(CarAction.LYNK_UNLOCK, find), false));
    }

    @Test public void exclusiveCommandsKeepTheWholeVehicleGateInBothDirections() {
        ControlDispatches<Object> commands = new ControlDispatches<>();
        Object find = new Object();
        commands.add(function(CarAction.FIND), find, false);
        assertEquals(ALL, commands.block(function(CarAction.LOCK), true));
        assertTrue(commands.remove(function(CarAction.FIND), find));

        commands.add(function(CarAction.LOCK), new Object(), true);
        assertEquals(ALL, commands.block(function(CarAction.CLIMATE), false));
        assertEquals(ALL, commands.block(null, false));
        commands.clear();
        assertEquals(NONE, commands.block(null, true));
    }

    @Test public void aPreviousObservationCannotReleaseANewerCommandForTheSameFunction() {
        ControlDispatches<Object> commands = new ControlDispatches<>();
        Object first = new Object();
        Object second = new Object();
        commands.add(function(CarAction.CLIMATE), first, false);
        assertTrue(commands.remove(function(CarAction.CLIMATE), first));
        commands.add(function(CarAction.COOL), second, false);

        assertFalse(commands.remove(function(CarAction.CLIMATE), first));
        assertEquals(FUNCTION, commands.block(function(CarAction.CLIMATE), false));
        assertTrue(commands.remove(function(CarAction.COOL), second));
    }
}
