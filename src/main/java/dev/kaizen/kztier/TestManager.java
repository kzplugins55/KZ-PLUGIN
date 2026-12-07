package dev.kaizen.kztier;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TestManager implements Listener {
    private final KZTiertestPlugin plugin;
    private final ArrayDeque<TestRequest> requests = new ArrayDeque<>();
    private final Map<UUID, TestSession> sessionsByPlayer = new HashMap<>();
    private final Map<UUID, UUID> activePlayersByTester = new HashMap<>();
    private final Map<UUID, TestRequest> assignments = new HashMap<>();
    private boolean open;
    private Instant closesAt;
    private BukkitTask expiryTask;

    public TestManager(KZTiertestPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(Duration duration) {
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        open = true;
        closesAt = Instant.now().plus(duration);
        long seconds = duration.getSeconds();
        long ticks = seconds > Long.MAX_VALUE / 20 ? Long.MAX_VALUE : Math.max(1, seconds * 20);
        expiryTask = Bukkit.getScheduler().runTaskLater(plugin, () -> stop(true), ticks);
        plugin.getServer().broadcast(plugin.messages().component(
                plugin.config().getString("prefix", "") +
                        plugin.config().getString("messages.testing-started", "")
                                .replace("<time>", formatRemaining())));
        assignQueuedRequests();
    }

    public void stop(boolean announce) {
        if (!open && requests.isEmpty() && sessionsByPlayer.isEmpty()) {
            return;
        }
        open = false;
        closesAt = null;
        if (expiryTask != null) {
            expiryTask.cancel();
            expiryTask = null;
        }
        for (TestSession session : List.copyOf(sessionsByPlayer.values())) {
            sessionsByPlayer.remove(session.playerId());
            activePlayersByTester.remove(session.testerId());
            plugin.recordTest(session, TestOutcome.STOPPED);
            Player player = Bukkit.getPlayer(session.playerId());
            Player tester = Bukkit.getPlayer(session.testerId());
            if (player != null) {
                plugin.messages().send(player, "test-stopped");
            }
            if (tester != null) {
                plugin.messages().send(tester, "test-stopped");
            }
        }
        requests.clear();
        assignments.clear();
        if (announce) {
            plugin.getServer().broadcast(plugin.messages().component(
                    plugin.config().getString("prefix", "") +
                            plugin.config().getString("messages.testing-stopped", "")));
        }
    }

    public boolean isOpen() {
        return open;
    }

    public String formatRemaining() {
        if (!open || closesAt == null) {
            return "closed";
        }
        long seconds = Math.max(0, Duration.between(Instant.now(), closesAt).toSeconds());
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remainingSeconds = seconds % 60;
        return hours > 0 ? "%dh %dm".formatted(hours, minutes)
                : minutes > 0 ? "%dm %ds".formatted(minutes, remainingSeconds)
                : "%ds".formatted(remainingSeconds);
    }

    public int queuedCount() {
        return requests.size();
    }

    public boolean request(Player player, Gamemode gamemode) {
        if (!plugin.isDatabaseReady()) {
            plugin.messages().send(player, "database-loading");
            return false;
        }
        if (!open) {
            plugin.messages().send(player, "testing-closed");
            return false;
        }
        if (sessionsByPlayer.containsKey(player.getUniqueId())
                || requests.stream().anyMatch(request -> request.playerId.equals(player.getUniqueId()))) {
            plugin.messages().send(player, "already-testing");
            return false;
        }
        int maxQueue = plugin.config().getInt("testing.maximum-queue-size", 100);
        if (requests.size() >= maxQueue) {
            player.sendMessage(plugin.messages().component("<red>The test request queue is full.</red>"));
            return false;
        }
        requests.addLast(new TestRequest(player.getUniqueId(), player.getName(), gamemode));
        plugin.messages().send(player, "request-created", Map.of("gamemode", gamemode.displayName()));
        assignQueuedRequests();
        return true;
    }

    public boolean approve(Player tester, Player requester) {
        TestRequest request = findRequest(requester.getUniqueId());
        if (request == null) {
            plugin.messages().send(tester, "no-request");
            return false;
        }
        if (!hasTesterPermission(tester)) {
            if (tester.getUniqueId().equals(request.assignedTester)) {
                releaseAssignment(request);
                assignQueuedRequests();
            }
            plugin.messages().send(tester, "not-tester");
            return false;
        }
        if (!tester.getUniqueId().equals(request.assignedTester)) {
            plugin.messages().send(tester, "not-tester");
            return false;
        }
        if (!open) {
            plugin.messages().send(tester, "testing-closed");
            return false;
        }
        if (tester.getUniqueId().equals(requester.getUniqueId())) {
            plugin.messages().send(tester, "already-testing");
            return false;
        }
        if (sessionsByPlayer.containsKey(tester.getUniqueId())) {
            releaseAssignment(request);
            assignQueuedRequests();
            plugin.messages().send(tester, "already-testing");
            return false;
        }
        requests.remove(request);
        assignments.remove(tester.getUniqueId());
        TestSession session = new TestSession(UUID.randomUUID(), requester.getUniqueId(), requester.getName(),
                tester.getUniqueId(), tester.getName(), request.gamemode);
        sessionsByPlayer.put(requester.getUniqueId(), session);
        activePlayersByTester.put(tester.getUniqueId(), requester.getUniqueId());
        plugin.messages().send(requester, "request-approved", Map.of("tester", tester.getName()));
        tester.sendMessage(plugin.messages().component("<green>Test accepted. Use /kzt result "
                + requester.getName() + " <win|loss|stopped> when finished.</green>"));
        assignQueuedRequests();
        return true;
    }

    public boolean complete(Player tester, Player requester, TestOutcome outcome) {
        TestSession session = sessionsByPlayer.get(requester.getUniqueId());
        if (session == null) {
            plugin.messages().send(tester, "no-request");
            return false;
        }
        if (!session.testerId().equals(tester.getUniqueId()) || !hasTesterPermission(tester)) {
            plugin.messages().send(tester, "not-tester");
            return false;
        }
        if (outcome != TestOutcome.STOPPED && !open) {
            plugin.messages().send(tester, "testing-closed");
            return false;
        }
        sessionsByPlayer.remove(requester.getUniqueId());
        activePlayersByTester.remove(tester.getUniqueId());
        plugin.recordTest(session, outcome);
        if (outcome == TestOutcome.STOPPED) {
            plugin.messages().send(requester, "test-stopped");
            plugin.messages().send(tester, "test-stopped");
        }
        assignQueuedRequests();
        return true;
    }

    public String queueDescription() {
        if (requests.isEmpty()) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        int position = 1;
        for (TestRequest request : requests) {
            String tester = request.assignedTester == null ? "unassigned"
                    : Bukkit.getOfflinePlayer(request.assignedTester).getName();
            builder.append(position++).append(". ").append(request.playerName)
                    .append(" - ").append(request.gamemode.displayName())
                    .append(" (").append(tester == null ? "assigned" : tester).append(")\n");
        }
        return builder.toString().stripTrailing();
    }

    public void playerQuit(Player player) {
        UUID playerId = player.getUniqueId();
        TestSession session = sessionsByPlayer.remove(playerId);
        if (session == null) {
            UUID requesterId = activePlayersByTester.remove(playerId);
            if (requesterId != null) {
                session = sessionsByPlayer.remove(requesterId);
            }
        }
        if (session != null) {
            sessionsByPlayer.remove(session.playerId());
            activePlayersByTester.remove(session.testerId());
            plugin.recordTest(session, TestOutcome.STOPPED);
            UUID otherId = session.playerId().equals(playerId) ? session.testerId() : session.playerId();
            Player other = Bukkit.getPlayer(otherId);
            if (other != null) {
                plugin.messages().send(other, "test-stopped");
            }
        }

        Iterator<TestRequest> iterator = requests.iterator();
        while (iterator.hasNext()) {
            TestRequest request = iterator.next();
            if (request.playerId.equals(playerId)) {
                iterator.remove();
            } else if (playerId.equals(request.assignedTester)) {
                request.assignedTester = null;
            }
        }
        assignments.remove(playerId);
        assignQueuedRequests();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        assignQueuedRequests();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        playerQuit(event.getPlayer());
    }

    private TestRequest findRequest(UUID playerId) {
        return requests.stream().filter(request -> request.playerId.equals(playerId)).findFirst().orElse(null);
    }

    private boolean hasTesterPermission(Player tester) {
        return tester.hasPermission(plugin.config().getString("testing.tester-permission", "kztier.tester"));
    }

    private void assignQueuedRequests() {
        if (!open) {
            return;
        }
        for (TestRequest request : new ArrayList<>(requests)) {
            Player requester = Bukkit.getPlayer(request.playerId);
            if (requester == null) {
                requests.remove(request);
                continue;
            }
            Player assignedTester = request.assignedTester == null
                    ? null : Bukkit.getPlayer(request.assignedTester);
            if (request.assignedTester != null && (assignedTester == null
                    || !hasTesterPermission(assignedTester)
                    || activePlayersByTester.containsKey(request.assignedTester)
                    || sessionsByPlayer.containsKey(request.assignedTester))) {
                releaseAssignment(request);
            }
            if (request.assignedTester != null) {
                continue;
            }
            Player tester = Bukkit.getOnlinePlayers().stream()
                    .filter(this::hasTesterPermission)
                    .filter(candidate -> !candidate.getUniqueId().equals(request.playerId))
                    .filter(candidate -> !activePlayersByTester.containsKey(candidate.getUniqueId()))
                    .filter(candidate -> !sessionsByPlayer.containsKey(candidate.getUniqueId()))
                    .filter(candidate -> !assignments.containsKey(candidate.getUniqueId()))
                    .findFirst().orElse(null);
            if (tester == null) {
                continue;
            }
            request.assignedTester = tester.getUniqueId();
            assignments.put(tester.getUniqueId(), request);
            plugin.messages().send(requester, "request-assigned", Map.of(
                    "gamemode", request.gamemode.displayName(), "tester", tester.getName()));
            plugin.messages().send(tester, "tester-request", Map.of(
                    "player", requester.getName(), "gamemode", request.gamemode.displayName()));
        }
    }

    private void releaseAssignment(TestRequest request) {
        if (request.assignedTester != null) {
            assignments.remove(request.assignedTester, request);
            request.assignedTester = null;
        }
    }
}
