package ru.sensoterra.server.controller;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import ru.sensoterra.server.entity.Device;
import ru.sensoterra.server.entity.DeviceLocation;
import ru.sensoterra.server.service.DeviceAccessService;
import ru.sensoterra.server.service.Era5ArchiveUpdater;

import java.time.Instant;
import java.util.Objects;

@Controller("/api/devices/{chipId}/location")
@Secured(SecurityRule.IS_AUTHENTICATED)
public class DeviceLocationController {
    private final DeviceAccessService access;
    private final EntityManager em;
    private final ApplicationEventPublisher<Era5ArchiveUpdater.LocationChanged> locationEvents;

    public DeviceLocationController(DeviceAccessService access, EntityManager em,
                                    ApplicationEventPublisher<Era5ArchiveUpdater.LocationChanged> locationEvents) {
        this.access = access;
        this.em = em;
        this.locationEvents = locationEvents;
    }

    @Get
    @Transactional
    public Location get(Long chipId) {
        access.requireView(chipId);
        requireLocationDevice(access.device(chipId));
        var current = latest(chipId);
        return current == null ? new Location(null, null, null)
                : new Location(current.getLatitude(), current.getLongitude(), first(chipId).getEffectiveAt());
    }

    @Put
    @Transactional
    public Location update(Long chipId, @Body Location request) {
        access.requireManageAccess(chipId);
        if (!inRange(request.latitude(), 90) || !inRange(request.longitude(), 180)) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Укажите допустимые широту и долготу");
        }
        requireLocationDevice(em.find(Device.class, chipId, LockModeType.PESSIMISTIC_WRITE));
        var current = latest(chipId);
        var now = Instant.now();
        var from = request.effectiveFrom();
        if (from != null && from.isAfter(now)) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Дата не может быть в будущем");
        }
        boolean sameCoordinates = current != null
                && Objects.equals(current.getLatitude(), request.latitude())
                && Objects.equals(current.getLongitude(), request.longitude());
        if (current != null && from != null) {
            if (!sameCoordinates) {
                throw new HttpStatusException(HttpStatus.BAD_REQUEST,
                        "Сохраните изменение даты отдельно от изменения координат");
            }
            var history = earliestLocations(chipId, 2);
            if (history.size() > 1 && !from.isBefore(history.get(1).getEffectiveAt())) {
                throw new HttpStatusException(HttpStatus.BAD_REQUEST,
                        "Дата первой записи должна быть раньше следующего переезда");
            }
            history.getFirst().setEffectiveAt(from);
            locationEvents.publishEvent(new Era5ArchiveUpdater.LocationChanged());
            return locationOf(current);
        }
        if (sameCoordinates) return locationOf(current);
        var location = new DeviceLocation();
        location.setDeviceId(chipId);
        location.setLatitude(request.latitude());
        location.setLongitude(request.longitude());
        location.setEffectiveAt(from == null ? now : from);
        em.persist(location);
        locationEvents.publishEvent(new Era5ArchiveUpdater.LocationChanged());
        return locationOf(location);
    }

    private DeviceLocation latest(Long chipId) {
        return em.createQuery("""
                SELECT l FROM DeviceLocation l WHERE l.deviceId = :chipId
                ORDER BY l.effectiveAt DESC, l.id DESC
                """, DeviceLocation.class)
                .setParameter("chipId", chipId)
                .setMaxResults(1)
                .getResultStream().findFirst().orElse(null);
    }

    private DeviceLocation first(Long chipId) {
        return earliestLocations(chipId, 1).getFirst();
    }

    private java.util.List<DeviceLocation> earliestLocations(Long chipId, int limit) {
        return em.createQuery("""
                SELECT l FROM DeviceLocation l WHERE l.deviceId = :chipId
                ORDER BY l.effectiveAt, l.id
                """, DeviceLocation.class)
                .setParameter("chipId", chipId).setMaxResults(limit).getResultList();
    }

    private static void requireLocationDevice(Device device) {
        if (device == null || !("BLOCK".equals(device.getDeviceType()) || "INDIVIDUAL_SENSOR".equals(device.getDeviceType()))) {
            throw new HttpStatusException(HttpStatus.NOT_FOUND, "Device not found");
        }
    }

    private static boolean inRange(Double coordinate, int limit) {
        return coordinate != null && Double.isFinite(coordinate) && Math.abs(coordinate) <= limit;
    }

    private static Location locationOf(DeviceLocation location) {
        return new Location(location.getLatitude(), location.getLongitude(), null);
    }

    @Serdeable
    public record Location(@Nullable Double latitude, @Nullable Double longitude,
                           @Nullable Instant effectiveFrom) {}
}
