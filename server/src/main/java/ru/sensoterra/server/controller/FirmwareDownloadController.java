package ru.sensoterra.server.controller;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import ru.sensoterra.server.service.FirmwareDispatchStore;

import java.util.UUID;

@Controller("/api/firmware/download")
@Secured(SecurityRule.IS_ANONYMOUS)
@ExecuteOn(TaskExecutors.BLOCKING)
public class FirmwareDownloadController {
    private final FirmwareDispatchStore dispatches;

    public FirmwareDownloadController(FirmwareDispatchStore dispatches) {
        this.dispatches = dispatches;
    }

    @Get(value = "/{token}", produces = MediaType.APPLICATION_OCTET_STREAM)
    public HttpResponse<byte[]> download(UUID token) {
        return HttpResponse.ok(dispatches.download(token))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=firmware.bin")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff");
    }
}
