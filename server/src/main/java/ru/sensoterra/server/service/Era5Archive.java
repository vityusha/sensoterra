package ru.sensoterra.server.service;

import java.time.YearMonth;
import java.util.Locale;

public record Era5Archive(double latitude, double longitude) {
    public static Era5Archive forLocation(double latitude, double longitude) {
        return new Era5Archive(Math.round(latitude * 10) / 10.0, Math.round(longitude * 10) / 10.0);
    }

    private String gridKey() {
        return String.format(Locale.ROOT, "%.1f_%.1f", latitude, longitude);
    }

    public String manualFile() {
        return gridKey() + ".nc";
    }

    public String monthlyFile(YearMonth month) {
        return gridKey() + "_" + month + ".nc";
    }
}
