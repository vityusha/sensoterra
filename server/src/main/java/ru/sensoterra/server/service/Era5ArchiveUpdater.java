package ru.sensoterra.server.service;

import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.transaction.annotation.TransactionalEventListener;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ucar.nc2.NetcdfFiles;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.sql.SQLException;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipInputStream;

@Singleton
@Requires(property = "sensoterra.cds-api-key", pattern = "\\S+")
@Requires(property = "sensoterra.era5-land-directory", pattern = "(?s).*\\S.*")
public class Era5ArchiveUpdater {
    private static final Logger LOG = LoggerFactory.getLogger(Era5ArchiveUpdater.class);
    private static final URI API = URI.create("https://cds.climate.copernicus.eu/api/retrieve/v1/");
    private static final Duration TIMEOUT = Duration.ofSeconds(40);
    private static final int MAX_JOBS = 4;
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private final ConnectionOperations<Connection> database;
    private final JsonMapper json;
    private final String token;
    private final Path directory;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final Map<Target, Job> pending = new HashMap<>();
    private final Map<Target, Instant> retryAfter = new HashMap<>();
    private final AtomicBoolean locationChanged = new AtomicBoolean();
    private Instant nextRegularRefresh = Instant.EPOCH;

    Era5ArchiveUpdater(ConnectionOperations<Connection> database, JsonMapper json,
                       @Value("${sensoterra.cds-api-key}") String token,
                       @Value("${sensoterra.era5-land-directory}") String directory) {
        this.database = database;
        this.json = json;
        this.token = token;
        this.directory = Path.of(directory);
    }

    public record LocationChanged() {}

    @TransactionalEventListener(TransactionalEventListener.TransactionPhase.AFTER_COMMIT)
    public void requestRefresh(LocationChanged event) {
        locationChanged.set(true);
    }

    @Scheduled(initialDelay = "30s", fixedDelay = "1m")
    void refresh() {
        var now = Instant.now();
        boolean scheduled = !now.isBefore(nextRegularRefresh);
        boolean requested = locationChanged.getAndSet(false);
        if (!scheduled && !requested && pending.isEmpty()) return;
        if (scheduled) nextRegularRefresh = now.plus(Duration.ofHours(1));
        var availableThrough = now.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(6);
        try {
            Files.createDirectories(directory);
            retryAfter.values().removeIf(deadline -> !deadline.isAfter(now));
            for (var target : List.copyOf(pending.keySet())) {
                try {
                    poll(target, pending.get(target), now);
                } catch (IOException | RuntimeException ex) {
                    pending.remove(target);
                    defer(target, now, ex);
                }
            }
            for (var target : targets(availableThrough)) {
                if (pending.size() >= MAX_JOBS) break;
                if (pending.containsKey(target) || retryAfter.containsKey(target)) continue;
                var through = target.month().atEndOfMonth();
                if (through.isAfter(availableThrough)) through = availableThrough;
                var file = directory.resolve(target.grid().monthlyFile(target.month()));
                if (Files.isRegularFile(file) && Files.getLastModifiedTime(file).compareTo(watermark(through)) >= 0) continue;
                try {
                    pending.put(target, new Job(submit(target, through), through, now));
                } catch (IOException | RuntimeException ex) {
                    defer(target, now, ex);
                    break;
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException ex) {
            logFailure(ex);
        }
    }

    private Set<Target> targets(LocalDate through) {
        return database.executeRead(status -> {
            try {
                return targets(status.getConnection(), through);
            } catch (SQLException ex) {
                throw new IllegalStateException("Could not read ERA5-Land locations", ex);
            }
        });
    }

    private Set<Target> targets(Connection connection, LocalDate through) throws SQLException {
        var earliest = through.minusDays(365);
        var targets = new LinkedHashSet<Target>();
        var sql = """
                SELECT latitude, longitude, effective_at, next_at FROM (
                    SELECT latitude, longitude, effective_at,
                           lead(effective_at) OVER (PARTITION BY device_id ORDER BY effective_at, id) AS next_at
                    FROM device_location
                ) locations WHERE effective_at < ? AND (next_at IS NULL OR next_at > ?)
                ORDER BY effective_at DESC
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, through.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));
            statement.setObject(2, earliest.atStartOfDay().atOffset(ZoneOffset.UTC));
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    var start = rows.getTimestamp("effective_at").toInstant().atOffset(ZoneOffset.UTC).toLocalDate();
                    var next = rows.getTimestamp("next_at");
                    var end = next == null ? through : next.toInstant().minusNanos(1).atOffset(ZoneOffset.UTC).toLocalDate();
                    if (start.isBefore(earliest)) start = earliest;
                    if (end.isAfter(through)) end = through;
                    var grid = Era5Archive.forLocation(rows.getDouble("latitude"), rows.getDouble("longitude"));
                    for (var month = YearMonth.from(end); !month.isBefore(YearMonth.from(start)); month = month.minusMonths(1)) {
                        targets.add(new Target(grid, month));
                    }
                }
            }
        }
        return targets;
    }

    private String submit(Target target, LocalDate through) throws IOException, InterruptedException {
        var grid = target.grid();
        var input = Map.of("variable", List.of("2m_dewpoint_temperature", "2m_temperature"),
                "location", Map.of("longitude", grid.longitude(), "latitude", grid.latitude()),
                "date", List.of(target.month().atDay(1) + "/" + through), "data_format", "netcdf");
        var reply = call("processes/reanalysis-era5-land-timeseries/execution",
                HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(Map.of("inputs", input))));
        var id = reply.get("jobID").getStringValue();
        if (!id.matches("[a-zA-Z0-9_-]{1,100}")) throw new IOException("Invalid CDS job ID");
        return id;
    }

    private void poll(Target target, Job job, Instant now) throws IOException, InterruptedException {
        if (job.started().plus(Duration.ofDays(1)).isBefore(now)) throw new IOException("CDS job expired");
        String path = "jobs/" + job.id();
        String status = call(path, null).get("status").getStringValue();
        switch (status) {
            case "accepted", "queued", "running" -> { }
            case "successful" -> {
                var asset = call(path + "/results", null).get("asset").get("value");
                var url = API.resolve(path + "/results").resolve(asset.get("href").getStringValue());
                if (!"https".equalsIgnoreCase(url.getScheme())) throw new IOException("Expected an HTTPS archive URL");
                download(url, target, job.through());
                pending.remove(target);
            }
            default -> throw new IOException("CDS job did not complete");
        }
    }

    private JsonNode call(String path, HttpRequest.BodyPublisher body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(API.resolve(path)).timeout(TIMEOUT)
                .header("PRIVATE-TOKEN", token).header("Accept", "application/json");
        if (body != null) request.header("Content-Type", "application/json").POST(body);
        return json.readValue(request(request.build()), JsonNode.class);
    }

    private byte[] request(HttpRequest request) throws IOException, InterruptedException {
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() / 100 != 2) throw new IOException("CDS HTTP " + response.statusCode());
            var bytes = body.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("CDS response exceeds size limit");
            return bytes;
        }
    }

    private void download(URI url, Target target, LocalDate through) throws IOException, InterruptedException {
        // Signed archive URLs can point to another host. Only the CDS API requests carry the token.
        var bytes = request(HttpRequest.newBuilder(url).timeout(TIMEOUT).build());
        if (bytes.length >= 2 && bytes[0] == 'P' && bytes[1] == 'K') {
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                var entry = zip.getNextEntry();
                if (entry == null || entry.isDirectory() || !entry.getName().endsWith(".nc")) {
                    throw new IOException("Missing NetCDF in CDS archive");
                }
                bytes = zip.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new IOException("NetCDF exceeds size limit");
            }
        }
        var staging = Files.createTempFile(directory, "era5-", ".nc.tmp");
        try {
            Files.write(staging, bytes);
            try (var nc = NetcdfFiles.open(staging.toString())) {
                if (nc.findVariable("t2m") == null || nc.findVariable("d2m") == null) {
                    throw new IOException("Incomplete ERA5-Land file");
                }
            }
            // Record the last requested UTC day so completed jobs survive restarts.
            Files.setLastModifiedTime(staging, watermark(through));
            Files.move(staging, directory.resolve(target.grid().monthlyFile(target.month())),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private static FileTime watermark(LocalDate through) {
        return FileTime.from(through.atStartOfDay().toInstant(ZoneOffset.UTC));
    }

    private void defer(Target target, Instant now, Exception ex) {
        retryAfter.put(target, now.plus(Duration.ofHours(1)));
        logFailure(ex);
    }

    private static void logFailure(Exception ex) {
        // Do not log signed URLs, tokens, or coordinates.
        String message = ex.getMessage();
        LOG.warn("ERA5-Land refresh failed: {}",
                message != null && message.matches("CDS HTTP [0-9]{3}") ? message : ex.getClass().getSimpleName());
    }

    private record Target(Era5Archive grid, YearMonth month) {}
    private record Job(String id, LocalDate through, Instant started) {}
}
