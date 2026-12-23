package ru.sensoterra.server;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.client.multipart.MultipartBody;
import io.micronaut.context.annotation.Property;
import io.micronaut.json.JsonMapper;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ru.sensoterra.server.mqtt.MqttClientService;
import ru.sensoterra.server.service.MqttMessageProcessor;
import ru.sensoterra.server.service.TelemetryService;
import ru.sensoterra.server.service.FirmwareUpdateService;
import ru.sensoterra.server.service.FirmwareReleaseService.ReleaseView;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@MicronautTest(transactional = false)
@Property(name = "sensoterra.firmware.base-url", value = "https://firmware.example.test")
class FirmwareReleaseTest {
    @Inject
    @Client("/")
    HttpClient client;

    @Inject JsonMapper json;
    @Inject MqttClientService mqtt;
    @Inject MqttMessageProcessor processor;
    @Inject TelemetryService telemetry;

    @MockBean(MqttClientService.class)
    MqttClientService mqttClient() {
        return mock(MqttClientService.class);
    }

    @Test
    void uploadRequiresAdminAndStartsPrivate() {
        var http = client.toBlocking();
        var user = http.retrieve(HttpRequest.POST("/api/auth/register",
                Map.of("username", "firmware-user", "password", "pw-123456")), Map.class);
        var admin = http.retrieve(HttpRequest.POST("/api/test/admin",
                Map.of("username", "firmware-admin", "password", "admin-pass-123")), Map.class);
        var body = MultipartBody.builder()
                .addPart("target", "ESP_MAIN")
                .addPart("version", "10203")
                .addPart("changeNotes", "Example change")
                .addPart("file", "firmware.bin", MediaType.APPLICATION_OCTET_STREAM_TYPE,
                        "abc".getBytes(StandardCharsets.UTF_8))
                .build();

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientResponseException.class,
                () -> http.exchange(HttpRequest.POST("/api/admin/firmware", body)
                        .contentType(MediaType.MULTIPART_FORM_DATA_TYPE).bearerAuth((String) user.get("token"))))
                .getStatus());

        String adminToken = (String) admin.get("token");
        var release = http.retrieve(HttpRequest.POST("/api/admin/firmware", body)
                .contentType(MediaType.MULTIPART_FORM_DATA_TYPE).bearerAuth(adminToken), ReleaseView.class);
        assertEquals(10203L, release.version());
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", release.sha256());
        assertFalse(release.publicAvailable());

        var published = http.retrieve(HttpRequest.PUT("/api/admin/firmware/" + release.id() + "/availability",
                Map.of("publicAvailable", true)).bearerAuth(adminToken), ReleaseView.class);
        assertTrue(published.publicAvailable());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientResponseException.class,
                () -> uploadSensor(adminToken, null)).getStatus());
        var draft = uploadSensor(adminToken, "0");
        assertEquals((short) 0, draft.sensorType());
        assertEquals((short) 1, uploadSensor(adminToken, "1").sensorType());
        assertEquals(HttpStatus.CONFLICT, assertThrows(HttpClientResponseException.class,
                () -> uploadSensor(adminToken, "0")).getStatus());
        assertEquals(HttpStatus.NO_CONTENT, http.exchange(
                HttpRequest.DELETE("/api/admin/firmware/" + draft.id()).bearerAuth(adminToken)).getStatus());
        assertEquals(draft.version(), uploadSensor(adminToken, "0").version());
    }

    private ReleaseView uploadSensor(String adminToken, String sensorType) {
        var body = MultipartBody.builder()
                .addPart("target", "ESP_SENSORB")
                .addPart("version", "10203")
                .addPart("changeNotes", "Sensor update")
                .addPart("file", "firmware.bin", MediaType.APPLICATION_OCTET_STREAM_TYPE, new byte[]{42});
        if (sensorType != null) {
            body.addPart("sensorType", sensorType);
        }
        return client.toBlocking().retrieve(HttpRequest.POST("/api/admin/firmware", body.build())
                .contentType(MediaType.MULTIPART_FORM_DATA_TYPE).bearerAuth(adminToken), ReleaseView.class);
    }

    @Test
    void queuesPrivateReleaseAndRevokesDownloadAfterDeviceAcknowledgement() throws Exception {
        long deviceId = 9876543L;
        var http = client.toBlocking();
        var admin = http.retrieve(HttpRequest.POST("/api/test/admin",
                Map.of("username", "firmware-dispatch-admin", "password", "admin-pass-123")), Map.class);
        String adminToken = (String) admin.get("token");
        long matchingDeviceId = deviceId + 1;
        long differentTypeDeviceId = deviceId + 2;
        long legacyDeviceId = deviceId + 3;
        var account = http.retrieve(HttpRequest.GET("/api/auth/me").bearerAuth(adminToken), Map.class);
        for (long id : List.of(deviceId, matchingDeviceId, differentTypeDeviceId, legacyDeviceId)) {
            http.exchange(HttpRequest.POST("/api/test/admin/users/" + account.get("id") + "/devices",
                    Map.of("chipId", id, "deviceType", "INDIVIDUAL_SENSOR", "accessRole", "OWNER"))
                    .bearerAuth(adminToken));
            recordSensor(id, (short) (id == differentTypeDeviceId ? 0 : 1), id == legacyDeviceId ? 29999L : 30000L);
        }

        byte[] binary = {2, 0, 7};
        var body = MultipartBody.builder()
                .addPart("target", "ESP_SENSORA")
                .addPart("sensorType", "1")
                .addPart("version", "30203")
                .addPart("changeNotes", "Dispatch test")
                .addPart("file", "sensor.bin", MediaType.APPLICATION_OCTET_STREAM_TYPE, binary).build();
        var release = http.retrieve(HttpRequest.POST("/api/admin/firmware", body)
                .contentType(MediaType.MULTIPART_FORM_DATA_TYPE).bearerAuth(adminToken), ReleaseView.class);
        when(mqtt.isConnected()).thenReturn(true);
        var stmBody = MultipartBody.builder()
                .addPart("target", "STM_SENSORA")
                .addPart("sensorType", "1")
                .addPart("version", "30203")
                .addPart("changeNotes", "STM threshold test")
                .addPart("file", "stm.bin", MediaType.APPLICATION_OCTET_STREAM_TYPE, binary).build();
        http.retrieve(HttpRequest.POST("/api/admin/firmware", stmBody)
                .contentType(MediaType.MULTIPART_FORM_DATA_TYPE).bearerAuth(adminToken), ReleaseView.class);
        when(mqtt.publishRetained(anyString(), anyString())).thenReturn(true);

        String endpoint = "/api/devices/" + deviceId + "/firmware";
        var check = http.retrieve(HttpRequest.GET(endpoint).bearerAuth(adminToken), FirmwareUpdateService.CheckResult.class);
        assertEquals(List.of(release.id()), check.offers().stream().map(offer -> offer.release().id()).toList());
        var legacyCheck = http.retrieve(HttpRequest.GET("/api/devices/" + legacyDeviceId + "/firmware")
                .bearerAuth(adminToken), FirmwareUpdateService.CheckResult.class);
        assertTrue(legacyCheck.offers() == null || legacyCheck.offers().isEmpty());
        assertEquals(List.of(matchingDeviceId), check.peers().stream().map(FirmwareUpdateService.Peer::deviceId).toList());
        assertEquals(HttpStatus.OK, http.exchange(HttpRequest.POST(endpoint,
                Map.of("releaseIds", List.of(release.id()), "allDevices", true)).bearerAuth(adminToken)).getStatus());
        var payload = ArgumentCaptor.forClass(String.class);
        verify(mqtt).publishRetained(eq(deviceId + "/FIRMWARE"), payload.capture());
        verify(mqtt).publishRetained(eq(matchingDeviceId + "/FIRMWARE"), anyString());
        verify(mqtt, never()).publishRetained(eq(differentTypeDeviceId + "/FIRMWARE"), anyString());
        verify(mqtt, never()).publishRetained(eq(legacyDeviceId + "/FIRMWARE"), anyString());
        var command = json.readValue(payload.getValue(), FirmwareUpdateService.Package.class).updates().getFirst();
        assertEquals((short) 1, command.sensorType());
        assertEquals(30203L, command.version());
        assertEquals(release.sha256(), command.sha256());
        URI link = URI.create(command.url());
        assertEquals("https://firmware.example.test", link.getScheme() + "://" + link.getHost());
        var download = HttpRequest.GET(link.getPath()).accept(MediaType.APPLICATION_OCTET_STREAM_TYPE);
        assertArrayEquals(binary, http.retrieve(download, byte[].class));

        processor.process(deviceId + "/FIRMWARE", "", false);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientResponseException.class,
                () -> http.exchange(download, byte[].class)).getStatus());
        String releasePath = "/api/admin/firmware/" + release.id();
        assertEquals(HttpStatus.CONFLICT, assertThrows(HttpClientResponseException.class,
                () -> http.exchange(HttpRequest.DELETE(releasePath).bearerAuth(adminToken))).getStatus());
        var withdrawn = http.retrieve(HttpRequest.PUT(releasePath + "/withdraw", Map.of())
                .bearerAuth(adminToken), ReleaseView.class);
        assertTrue(withdrawn.withdrawn());
        assertTrue(withdrawn.canDelete());
        assertFalse(withdrawn.publicAvailable());
        var refreshed = http.retrieve(HttpRequest.GET(endpoint).bearerAuth(adminToken), FirmwareUpdateService.CheckResult.class);
        assertTrue(refreshed.offers() == null || refreshed.offers().isEmpty());
        assertEquals(HttpStatus.CONFLICT, assertThrows(HttpClientResponseException.class,
                () -> http.exchange(HttpRequest.DELETE(releasePath).bearerAuth(adminToken))).getStatus());
        processor.process(matchingDeviceId + "/FIRMWARE", "", false);
        assertEquals(HttpStatus.NO_CONTENT, http.exchange(
                HttpRequest.DELETE(releasePath).bearerAuth(adminToken)).getStatus());
    }

    private void recordSensor(long deviceId, short type, long mainVersion) {
        var sensor = new TelemetryService.SensorData();
        sensor.sensorType = type;
        sensor.mainFirmwareVersion = mainVersion;
        sensor.subFirmwareVersion = mainVersion < 30000L ? 30001L : 29999L;
        telemetry.onSensorEvent(deviceId, deviceId, sensor, Instant.now());
    }
}
