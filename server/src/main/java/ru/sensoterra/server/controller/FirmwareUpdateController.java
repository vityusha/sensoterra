package ru.sensoterra.server.controller;

import io.micronaut.http.annotation.*;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import ru.sensoterra.server.service.FirmwareUpdateService;

import java.util.List;
import java.util.Set;

@Controller("/api/devices/{deviceId}/firmware")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class FirmwareUpdateController {
    private final FirmwareUpdateService updates;

    public FirmwareUpdateController(FirmwareUpdateService updates) {
        this.updates = updates;
    }

    @Get
    public FirmwareUpdateService.CheckResult check(long deviceId) {
        return updates.check(deviceId);
    }

    @Post
    public List<FirmwareUpdateService.QueueResult> queue(long deviceId, @Body QueueRequest request) {
        return updates.queue(deviceId, request.releaseIds(), request.allDevices());
    }

    @Serdeable public record QueueRequest(Set<Long> releaseIds, boolean allDevices) {}
}
