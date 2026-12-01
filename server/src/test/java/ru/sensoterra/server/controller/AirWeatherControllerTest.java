package ru.sensoterra.server.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ucar.ma2.Array;
import ucar.ma2.DataType;
import ucar.nc2.Attribute;
import ucar.nc2.write.NetcdfFormatWriter;

import java.nio.file.Path;
import java.time.Instant;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AirWeatherControllerTest {
    @TempDir
    Path archive;

    @Test
    void readsHourlyPointDataWithinTheLocationPeriod() throws Exception {
        var file = archive.resolve("59.9_30.3.nc");
        var builder = NetcdfFormatWriter.createNewNetcdf3(file.toString());
        builder.addDimension("valid_time", 3);
        builder.addVariable("valid_time", DataType.DOUBLE, "valid_time")
                .addAttribute(new Attribute("units", "hours since 2026-01-01 00:00:00"));
        builder.addVariable("t2m", DataType.DOUBLE, "valid_time").addAttribute(new Attribute("units", "K"));
        builder.addVariable("d2m", DataType.DOUBLE, "valid_time").addAttribute(new Attribute("units", "K"));
        try (var writer = builder.build()) {
            writer.write("valid_time", values(0, 1, 2));
            writer.write("t2m", values(283.15, 293.15, 293.15));
            writer.write("d2m", values(283.15, 283.15, 283.15));
        }
        var start = Instant.parse("2026-01-01T01:00:00Z");
        var end = Instant.parse("2026-01-01T02:00:00Z");
        var points = new TreeMap<Instant, AirWeatherController.Point>();
        AirWeatherController.read(file, start, end, points);
        assertEquals(1, points.size());
        assertEquals(new AirWeatherController.Point(start, 20.0, 52.5), points.get(start));
    }

    private static Array values(double... values) {
        return Array.factory(DataType.DOUBLE, new int[]{values.length}, values);
    }
}
