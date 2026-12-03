package ru.sensoterra.server.controller;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import ru.sensoterra.server.entity.DeviceLocation;
import ru.sensoterra.server.service.DeviceAccessService;
import ru.sensoterra.server.service.Era5Archive;
import ucar.nc2.dataset.NetcdfDatasets;
import ucar.nc2.time.CalendarDateUnit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

@Controller("/api/devices/{deviceId}/air-weather")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AirWeatherController {
    private final DeviceAccessService access;
    private final EntityManager em;
    private final String archive;

    public AirWeatherController(DeviceAccessService access, EntityManager em,
                                @Value("${sensoterra.era5-land-directory}") String archive) {
        this.access = access;
        this.em = em;
        this.archive = archive;
    }

    @Get("{?from,to}")
    @Transactional
    public Weather get(Long deviceId, @QueryValue Instant from, @QueryValue Instant to) throws IOException {
        access.requireView(deviceId);
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(366)) > 0) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Select a period of up to 366 days");
        }
        var locations = new ArrayList<>(em.createQuery("""
                SELECT l FROM DeviceLocation l WHERE l.deviceId = :deviceId
                AND l.effectiveAt > :from AND l.effectiveAt <= :to ORDER BY l.effectiveAt, l.id
                """, DeviceLocation.class)
                .setParameter("deviceId", deviceId).setParameter("from", from).setParameter("to", to)
                .getResultList());
        em.createQuery("""
                SELECT l FROM DeviceLocation l WHERE l.deviceId = :deviceId AND l.effectiveAt <= :from
                ORDER BY l.effectiveAt DESC, l.id DESC
                """, DeviceLocation.class)
                .setParameter("deviceId", deviceId).setParameter("from", from).setMaxResults(1)
                .getResultList().stream().findFirst().ifPresent(location -> locations.addFirst(location));
        if (locations.isEmpty()) {
            boolean hasLocation = !em.createQuery("""
                    SELECT l.id FROM DeviceLocation l WHERE l.deviceId = :deviceId
                    """, Long.class).setParameter("deviceId", deviceId).setMaxResults(1).getResultList().isEmpty();
            return new Weather(hasLocation ? "location-unavailable" : "location-not-configured", List.of());
        }
        if (archive.isBlank()) return new Weather("archive-unavailable", List.of());
        var points = new TreeMap<Instant, Point>();
        for (int i = 0; i < locations.size(); i++) {
            var location = locations.get(i);
            var start = location.getEffectiveAt().isBefore(from) ? from : location.getEffectiveAt();
            var end = i + 1 < locations.size() ? locations.get(i + 1).getEffectiveAt() : to.plusNanos(1);
            if (!start.isBefore(end)) continue;
            var grid = Era5Archive.forLocation(location.getLatitude(), location.getLongitude());
            var directory = Path.of(archive);
            var file = directory.resolve(grid.manualFile());
            if (Files.isRegularFile(file)) read(file, start, end, points);
            var lastMonth = YearMonth.from(end.minusNanos(1).atOffset(ZoneOffset.UTC));
            for (var month = YearMonth.from(start.atOffset(ZoneOffset.UTC)); !month.isAfter(lastMonth); month = month.plusMonths(1)) {
                file = directory.resolve(grid.monthlyFile(month));
                if (Files.isRegularFile(file)) read(file, start, end, points);
            }
        }
        return new Weather("ok", List.copyOf(points.values()));
    }

    static void read(Path file, Instant start, Instant end, TreeMap<Instant, Point> points) throws IOException {
        try (var dataset = NetcdfDatasets.openDataset(file.toString())) {
            var time = dataset.findVariable("valid_time");
            if (time == null) time = dataset.findVariable("time");
            var temperature = dataset.findVariable("t2m");
            var dewpoint = dataset.findVariable("d2m");
            if (time == null || temperature == null || dewpoint == null || time.getRank() != 1
                    || temperature.getSize() != time.getSize() || dewpoint.getSize() != time.getSize()
                    || !"K".equals(temperature.getUnitsString()) || !"K".equals(dewpoint.getUnitsString())
                    || time.getUnitsString() == null) {
                throw new IOException("Expected an ERA5-Land NetCDF point time series");
            }
            var calendar = CalendarDateUnit.of(time.findAttributeString("calendar", null), time.getUnitsString());
            var times = time.read().getIndexIterator();
            var temperatures = temperature.read().getIndexIterator();
            var dewpoints = dewpoint.read().getIndexIterator();
            while (times.hasNext()) {
                var timestamp = Instant.ofEpochMilli(calendar.makeCalendarDate(times.getDoubleNext()).getMillis());
                double temp = temperatures.getDoubleNext() - 273.15;
                double dew = dewpoints.getDoubleNext() - 273.15;
                if (timestamp.isBefore(start) || !timestamp.isBefore(end) || !Double.isFinite(temp) || !Double.isFinite(dew)) continue;
                double humidity = 100 * Math.exp(17.625 * dew / (243.04 + dew) - 17.625 * temp / (243.04 + temp));
                if (Double.isFinite(humidity)) {
                    points.put(timestamp, new Point(timestamp, Math.round(temp * 10) / 10.0,
                            Math.round(Math.min(100, humidity) * 10) / 10.0));
                }
            }
        }
    }

    @Serdeable
    public record Weather(String status, List<Point> points) {}

    @Serdeable
    public record Point(Instant time, double temperature, double humidity) {}
}
