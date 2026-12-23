package ru.sensoterra.server.service;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.json.JsonMapper;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import ru.sensoterra.server.entity.Device;
import ru.sensoterra.server.entity.FirmwareTarget;
import ru.sensoterra.server.entity.Sensor;
import ru.sensoterra.server.entity.SensorRegistration;
import ru.sensoterra.server.mqtt.MqttClientService;
import ru.sensoterra.server.repository.DeviceRepository;
import ru.sensoterra.server.repository.SensorRegistrationRepository;
import ru.sensoterra.server.repository.SensorRepository;
import ru.sensoterra.server.service.FirmwareReleaseService.ReleaseView;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static ru.sensoterra.server.entity.FirmwareTarget.*;

@Singleton
public class FirmwareUpdateService {
    private static final long MIN_OTA_VERSION = 30000L;
    private final DeviceAccessService access;
    private final DeviceRepository devices;
    private final SensorRepository sensors;
    private final SensorRegistrationRepository registrations;
    private final FirmwareReleaseService releases;
    private final FirmwareDispatchStore dispatches;
    private final MqttClientService mqtt;
    private final JsonMapper json;
    private final String baseUrl;

    public FirmwareUpdateService(DeviceAccessService access, DeviceRepository devices, SensorRepository sensors,
                                 SensorRegistrationRepository registrations, FirmwareReleaseService releases,
                                 FirmwareDispatchStore dispatches, MqttClientService mqtt, JsonMapper json,
                                 @Value("${sensoterra.firmware.base-url:}") String baseUrl) {
        this.access = access;
        this.devices = devices;
        this.sensors = sensors;
        this.registrations = registrations;
        this.releases = releases;
        this.dispatches = dispatches;
        this.mqtt = mqtt;
        this.json = json;
        this.baseUrl = baseUrl.strip();
    }

    public CheckResult check(long deviceId) {
        access.requireView(deviceId);
        Device primary = device(deviceId);
        List<ReleaseView> catalog = visibleReleases();
        return new CheckResult(candidates(primary, catalog), possiblePeers(primary, catalog), access.canControl(deviceId));
    }

    public List<QueueResult> queue(long deviceId, Set<Long> releaseIds, boolean allDevices) {
        access.requireControl(deviceId);
        String origin = downloadOrigin();
        Device primary = device(deviceId);
        List<ReleaseView> catalog = visibleReleases();
        List<Offer> offers = candidates(primary, catalog);
        if (releaseIds == null || releaseIds.isEmpty()
                || !offers.stream().map(offer -> offer.release().id()).collect(Collectors.toSet()).containsAll(releaseIds)) {
            throw new HttpStatusException(HttpStatus.BAD_REQUEST, "Выберите доступные обновления для этого устройства");
        }
        if (!mqtt.isConnected()) {
            throw new HttpStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Нет связи с MQTT");
        }
        var result = new ArrayList<QueueResult>();
        result.add(publish(primary, releaseIds, origin));
        if (allDevices && result.getFirst().queued()) {
            for (Peer peer : possiblePeers(primary, catalog)) {
                var ids = peer.releaseIds().stream().filter(releaseIds::contains).collect(Collectors.toSet());
                if (!ids.isEmpty()) {
                    try {
                        access.requireControl(peer.deviceId());
                        result.add(publish(device(peer.deviceId()), ids, origin));
                    } catch (HttpStatusException e) {
                        result.add(new QueueResult(peer.deviceId(), false, e.getMessage()));
                    }
                }
            }
        }
        return result;
    }

    private QueueResult publish(Device device, Set<Long> ids, String origin) {
        long deviceId = device.getChipId();
        var links = dispatches.prepare(deviceId, ids);
        var entries = links.stream().map(link -> new Update(link.release().target(), link.release().sensorType(),
                link.release().version(), origin + "/api/firmware/download/" + link.token(), link.release().sha256()))
                .toList();
        try {
            boolean sent = mqtt.publishRetained(deviceId + "/FIRMWARE", json.writeValueAsString(new Package(entries)));
            return new QueueResult(deviceId, sent, sent ? null : "Не удалось отправить пакет. Повторите отправку.");
        } catch (IOException e) {
            throw new IllegalStateException("Cannot serialize firmware package", e);
        }
    }

    private List<Peer> possiblePeers(Device primary, List<ReleaseView> catalog) {
        return access.visibleChipIds().stream().filter(id -> !id.equals(primary.getChipId()))
                .filter(id -> access.canControl(id) && access.isOwner(id))
                .map(devices::findById).flatMap(java.util.Optional::stream)
                .filter(device -> primary.getDeviceType().equals(device.getDeviceType()))
                .map(device -> new Peer(device.getChipId(), candidates(device, catalog).stream()
                        .map(offer -> offer.release().id()).toList()))
                .filter(peer -> !peer.releaseIds().isEmpty()).toList();
    }

    private Device device(long id) {
        return devices.findById(id).orElseThrow(() -> new HttpStatusException(HttpStatus.NOT_FOUND, "Устройство не найдено"));
    }

    private List<ReleaseView> visibleReleases() {
        boolean admin = access.isAdmin();
        return releases.list().stream()
                .filter(release -> !release.withdrawn() && (admin || release.publicAvailable()))
                .toList();
    }

    private List<Offer> candidates(Device device, List<ReleaseView> catalog) {
        Map<Component, Versions> installed = new LinkedHashMap<>();
        Long id = device.getChipId();
        if ("BLOCK".equals(device.getDeviceType())) {
            if (!supportsFirmwareUpdates(device.getMainFirmwareVersion())) return List.of();
            record(installed, ESP_MAIN, null, device.getMainFirmwareVersion());
            if (supportsFirmwareUpdates(device.getSubFirmwareVersion())) {
                record(installed, ESP_SUB, null, device.getSubFirmwareVersion());
            }
            Set<Long> registered = registrations.findByDeviceIdAndSensorChipIdIsNotNull(id).stream()
                    .map(SensorRegistration::getSensorChipId).collect(Collectors.toSet());
            sensors.findByDeviceId(id).stream().filter(sensor -> registered.contains(sensor.getSensorChipId()))
                    .forEach(sensor -> recordSensor(installed, sensor, ESP_SENSORB, STM_SENSORB));
        } else if ("INDIVIDUAL_SENSOR".equals(device.getDeviceType())) {
            sensors.findByDeviceIdAndSensorChipId(id, id)
                    .ifPresent(sensor -> recordSensor(installed, sensor, ESP_SENSORA, STM_SENSORA));
        }
        var result = new ArrayList<Offer>();
        installed.forEach((component, versions) -> {
            List<ReleaseView> history = catalog.stream()
                    .filter(release -> release.target() == component.target()
                            && Objects.equals(release.sensorType(), component.sensorType())
                            && release.version() > versions.oldest())
                    .sorted(Comparator.comparingLong(ReleaseView::version)).toList();
            if (!history.isEmpty() && history.getLast().version() >= versions.newest()) {
                result.add(new Offer(versions.oldest(), history.getLast(), history));
            }
        });
        return result;
    }

    private boolean supportsFirmwareUpdates(Long version) {
        return version != null && version >= MIN_OTA_VERSION;
    }

    private void recordSensor(Map<Component, Versions> installed, Sensor sensor, FirmwareTarget esp, FirmwareTarget stm) {
        Short sensorType = sensor.getSensorType();
        if (sensorType == null || sensorType < 0 || !supportsFirmwareUpdates(sensor.getMainFirmwareVersion())) return;
        record(installed, esp, sensorType, sensor.getMainFirmwareVersion());
        if (supportsFirmwareUpdates(sensor.getSubFirmwareVersion())) {
            record(installed, stm, sensorType, sensor.getSubFirmwareVersion());
        }
    }

    private void record(Map<Component, Versions> installed, FirmwareTarget target, Short sensorType, Long version) {
        if (version != null) {
            installed.merge(new Component(target, sensorType), new Versions(version, version),
                    (a, b) -> new Versions(Math.min(a.oldest(), b.oldest()), Math.max(a.newest(), b.newest())));
        }
    }

    private String downloadOrigin() {
        try {
            URI origin = URI.create(baseUrl);
            if ("https".equalsIgnoreCase(origin.getScheme()) && origin.getHost() != null
                    && origin.getRawUserInfo() == null && origin.getRawQuery() == null && origin.getRawFragment() == null
                    && (origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
                return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            }
        } catch (IllegalArgumentException ignored) {
        }
        throw new HttpStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Серверу требуется HTTPS-адрес для загрузки прошивок");
    }

    private record Component(FirmwareTarget target, Short sensorType) {}
    private record Versions(long oldest, long newest) {}
    @Serdeable public record Update(FirmwareTarget target, Short sensorType, long version, String url, String sha256) {}
    @Serdeable public record Package(List<Update> updates) {}
    @Serdeable public record Offer(long currentVersion, ReleaseView release, List<ReleaseView> history) {}
    @Serdeable public record Peer(long deviceId, List<Long> releaseIds) {}
    @Serdeable public record CheckResult(List<Offer> offers, List<Peer> peers, boolean canControl) {}
    @Serdeable public record QueueResult(long deviceId, boolean queued, String error) {}
}
