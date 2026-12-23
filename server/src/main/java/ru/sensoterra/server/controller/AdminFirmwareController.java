package ru.sensoterra.server.controller;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.*;
import io.micronaut.http.multipart.CompletedFileUpload;
import io.micronaut.security.annotation.Secured;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import ru.sensoterra.server.entity.FirmwareTarget;
import ru.sensoterra.server.service.FirmwareReleaseService;
import ru.sensoterra.server.service.FirmwareReleaseService.ReleaseView;

import java.io.IOException;
import java.util.List;

@Controller("/api/admin/firmware")
@Secured("ADMIN")
@ExecuteOn(TaskExecutors.BLOCKING)
public class AdminFirmwareController {
    private final FirmwareReleaseService firmware;

    public AdminFirmwareController(FirmwareReleaseService firmware) {
        this.firmware = firmware;
    }

    @Get
    public List<ReleaseView> list() {
        return firmware.list();
    }

    @Post(consumes = MediaType.MULTIPART_FORM_DATA)
    public ReleaseView upload(@Part("target") FirmwareTarget target, @Part("version") long version,
                              @Nullable @Part("sensorType") Short sensorType,
                              @Part("changeNotes") String changeNotes, @Part("file") CompletedFileUpload file)
            throws IOException {
        return firmware.create(target, sensorType, version, changeNotes, file.getFilename(), file.getBytes());
    }

    @Put("/{id}/availability")
    public ReleaseView setAvailability(long id, @Body Availability request) {
        return firmware.setAvailability(id, request.publicAvailable());
    }

    @Serdeable
    public record Availability(boolean publicAvailable) {}

    @Put("/{id}/withdraw")
    public ReleaseView withdraw(long id) {
        return firmware.withdraw(id);
    }

    @Delete("/{id}")
    @Status(io.micronaut.http.HttpStatus.NO_CONTENT)
    public void delete(long id) {
        firmware.delete(id);
    }
}
