package com.otrong.carcontrol.watch;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class VehicleMotionColorTest {
    @Test
    public void vehicleStatesUseDistinctColorsAndDayContrast() {
        assertEquals(0xff53b9f5, VehicleMotionColor.of("已驻车", false));
        assertEquals(0xff17648f, VehicleMotionColor.of("已驻车", true));
        assertEquals(0xffffb16a, VehicleMotionColor.of("已驻车 · 车窗未关", false));
        assertEquals(0xff55d8c8, VehicleMotionColor.of("行驶中", false));
        assertEquals(0xffc7a7ff, VehicleMotionColor.of("充电中", false));
        assertEquals(0xff8999a6, VehicleMotionColor.of("状态未知", false));
    }
}
