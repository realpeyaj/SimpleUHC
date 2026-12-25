package dev.uhcroyale.match;

import net.kyori.adventure.text.format.NamedTextColor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class TeamManager {

    public static final class UhcTeam {
        private final String name;
        private UUID leader;
        private final int preferredSlot;
        private final boolean autoFilled;
        private volatile boolean open = true;
        private final Set<UUID> members = ConcurrentHashMap.newKeySet();

        UhcTeam(String name, UUID leader) {
            this(name, leader, 0, false);
        }

        UhcTeam(String name, UUID leader, int preferredSlot) {
            this(name, leader, preferredSlot, false);
        }

        UhcTeam(String name, UUID leader, int preferredSlot, boolean autoFilled) {
            this.name = name;
            this.leader = leader;
            this.preferredSlot = preferredSlot;
            this.autoFilled = autoFilled;
            this.members.add(leader);
        }

        public String name() {
            return name;
        }

        public UUID leader() {
            return leader;
        }

        public int preferredSlot() {
            return preferredSlot;
        }

        public boolean isAutoFilled() {
            return autoFilled;
        }

        public boolean isOpen() {
            return open;
        }

        public Set<UUID> members() {
            return Collections.unmodifiableSet(members);
        }

        public int size() {
            return members.size();
        }
    }

    public enum SlotJoinStatus {
        CREATED,
        JOINED,
        ALREADY_IN,
        LOCKED,
        FULL
    }

    public record SlotJoinResult(SlotJoinStatus status, UhcTeam team) {}

    public record MatchBadge(int number, NamedTextColor color, String colorName) {}

    private static final List<NamedTextColor> PALETTE = List.of(
        NamedTextColor.GOLD,
        NamedTextColor.AQUA,
        NamedTextColor.GREEN,
        NamedTextColor.LIGHT_PURPLE,
        NamedTextColor.RED,
        NamedTextColor.YELLOW,
        NamedTextColor.BLUE,
        NamedTextColor.DARK_AQUA,
        NamedTextColor.DARK_GREEN,
        NamedTextColor.DARK_PURPLE,
        NamedTextColor.DARK_RED,
        NamedTextColor.GRAY
    );

    private final Object teamLock = new Object();
    private final Map<String, UhcTeam> teamsByKey = new ConcurrentHashMap<>();
    private final Map<UUID, UhcTeam> playerTeams = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> pendingInvites = new ConcurrentHashMap<>();
    private final Set<UUID> teamChatToggled = ConcurrentHashMap.newKeySet();
    private final Map<UUID, MatchBadge> matchBadges = new ConcurrentHashMap<>();
    private final AtomicInteger badgeVersion = new AtomicInteger(0);

    public Optional<UhcTeam> teamOf(UUID playerId) {
        return Optional.ofNullable(playerTeams.get(playerId));
    }

    public Optional<UhcTeam> teamBySlot(int slotNumber) {
        if (slotNumber <= 0) {
            return Optional.empty();
        }
        synchronized (teamLock) {
            for (UhcTeam team : teamsByKey.values()) {
                if (team.preferredSlot() == slotNumber) {
                    return Optional.of(team);
                }
            }
            return Optional.empty();
        }
    }

    public static NamedTextColor colorForSlot(int slotNumber) {
        int idx = Math.max(0, slotNumber - 1) % PALETTE.size();
        return PALETTE.get(idx);
    }

    public SlotJoinResult joinOrClaimSlot(UUID playerId, int slotNumber, int maxTeamSize) {
        if (slotNumber <= 0) {
            return new SlotJoinResult(SlotJoinStatus.LOCKED, null);
        }
        synchronized (teamLock) {
            UhcTeam current = playerTeams.get(playerId);
            UhcTeam existing = null;
            for (UhcTeam team : teamsByKey.values()) {
                if (team.preferredSlot() == slotNumber) {
                    existing = team;
                    break;
                }
            }
            if (existing != null) {
                if (existing == current) {
                    return new SlotJoinResult(SlotJoinStatus.ALREADY_IN, existing);
                }
                if (!existing.isOpen()) {
                    return new SlotJoinResult(SlotJoinStatus.LOCKED, existing);
                }
                if (existing.size() >= maxTeamSize) {
                    return new SlotJoinResult(SlotJoinStatus.FULL, existing);
                }
                if (current != null) {
                    leaveLocked(playerId);
                }
                existing.members.add(playerId);
                playerTeams.put(playerId, existing);
                return new SlotJoinResult(SlotJoinStatus.JOINED, existing);
            }

            if (current != null) {
                leaveLocked(playerId);
            }
            String baseName = "Team" + slotNumber;
            String name = baseName;
            while (teamsByKey.containsKey(name.toLowerCase())) {
                name = name + "x";
            }
            UhcTeam created = new UhcTeam(name, playerId, slotNumber);
            teamsByKey.put(name.toLowerCase(), created);
            playerTeams.put(playerId, created);
            return new SlotJoinResult(SlotJoinStatus.CREATED, created);
        }
    }

    public Optional<Boolean> togglePrivacy(UUID playerId) {
        synchronized (teamLock) {
            UhcTeam team = playerTeams.get(playerId);
            if (team == null || !team.leader().equals(playerId)) {
                return Optional.empty();
            }
            team.open = !team.open;
            return Optional.of(team.open);
        }
    }

    public boolean areTeammates(UUID a, UUID b) {
        if (a.equals(b)) {
            return true;
        }
        UhcTeam teamA = playerTeams.get(a);
        return teamA != null && teamA == playerTeams.get(b);
    }

    public Optional<UhcTeam> createTeam(UUID leader, String rawName) {
        String clean = rawName.trim();
        if (clean.isEmpty() || clean.length() > 16) {
            return Optional.empty();
        }
        String key = clean.toLowerCase();
        synchronized (teamLock) {
            if (playerTeams.containsKey(leader) || teamsByKey.containsKey(key)) {
                return Optional.empty();
            }
            UhcTeam team = new UhcTeam(clean, leader);
            teamsByKey.put(key, team);
            playerTeams.put(leader, team);
            return Optional.of(team);
        }
    }

    public boolean invite(UUID target, UhcTeam team) {
        synchronized (teamLock) {
            if (playerTeams.containsKey(target)) {
                return false;
            }
            pendingInvites.computeIfAbsent(target, k -> ConcurrentHashMap.newKeySet())
                .add(team.name().toLowerCase());
            return true;
        }
    }

    public Optional<UhcTeam> acceptInvite(UUID playerId, String teamName, int maxTeamSize) {
        String key = teamName.trim().toLowerCase();
        synchronized (teamLock) {
            if (playerTeams.containsKey(playerId)) {
                return Optional.empty();
            }
            Set<String> invites = pendingInvites.get(playerId);
            if (invites == null || !invites.contains(key)) {
                return Optional.empty();
            }
            UhcTeam team = teamsByKey.get(key);
            if (team == null || team.size() >= maxTeamSize) {
                invites.remove(key);
                return Optional.empty();
            }
            invites.remove(key);
            if (invites.isEmpty()) {
                pendingInvites.remove(playerId);
            }
            team.members.add(playerId);
            playerTeams.put(playerId, team);
            return Optional.of(team);
        }
    }

    public Optional<UhcTeam> leave(UUID playerId) {
        synchronized (teamLock) {
            return leaveLocked(playerId);
        }
    }

    private Optional<UhcTeam> leaveLocked(UUID playerId) {
        UhcTeam team = playerTeams.remove(playerId);
        teamChatToggled.remove(playerId);
        if (team == null) {
            return Optional.empty();
        }
        team.members.remove(playerId);
        if (team.members.isEmpty()) {
            teamsByKey.remove(team.name().toLowerCase());
        } else if (team.leader.equals(playerId)) {
            team.leader = team.members.iterator().next();
        }
        return Optional.of(team);
    }

    public void handleQuit(UUID playerId) {
        handleQuit(playerId, false);
    }

    public boolean handleQuit(UUID playerId, boolean removeFromTeam) {
        pendingInvites.remove(playerId);
        if (removeFromTeam) {
            return leave(playerId).isPresent();
        }
        return false;
    }

    public boolean toggleTeamChat(UUID playerId) {
        if (teamChatToggled.contains(playerId)) {
            teamChatToggled.remove(playerId);
            return false;
        }
        teamChatToggled.add(playerId);
        return true;
    }

    public boolean isTeamChatEnabled(UUID playerId) {
        return teamChatToggled.contains(playerId);
    }

    /**
     * Groups queued participants into scatter units (existing teams + auto-filled solo groups).
     */
    public List<List<UUID>> buildMatchGroups(Collection<UUID> participants, int teamSize) {
        if (teamSize <= 1) {
            List<List<UUID>> solos = new ArrayList<>(participants.size());
            for (UUID id : participants) {
                solos.add(List.of(id));
            }
            return solos;
        }

        Map<UhcTeam, List<UUID>> grouped = new LinkedHashMap<>();
        List<UUID> ungrouped = new ArrayList<>();
        Set<UUID> validSet = new LinkedHashSet<>(participants);

        for (UUID id : validSet) {
            UhcTeam team = playerTeams.get(id);
            if (team != null) {
                grouped.computeIfAbsent(team, k -> new ArrayList<>()).add(id);
            } else {
                ungrouped.add(id);
            }
        }

        List<List<UUID>> result = new ArrayList<>();
        for (List<UUID> members : grouped.values()) {
            for (int i = 0; i < members.size(); i += teamSize) {
                result.add(new ArrayList<>(members.subList(i, Math.min(members.size(), i + teamSize))));
            }
        }

        for (int i = 0; i < ungrouped.size(); i += teamSize) {
            List<UUID> autoMembers = new ArrayList<>(ungrouped.subList(i, Math.min(ungrouped.size(), i + teamSize)));
            String autoName = "Team" + (result.size() + 1);
            while (teamsByKey.containsKey(autoName.toLowerCase())) {
                autoName = autoName + "x";
            }
            UhcTeam autoTeam = new UhcTeam(autoName, autoMembers.getFirst(), 0, true);
            for (UUID member : autoMembers) {
                autoTeam.members.add(member);
                playerTeams.put(member, autoTeam);
            }
            teamsByKey.put(autoName.toLowerCase(), autoTeam);
            result.add(autoMembers);
        }
        return result;
    }

    public void assignMatchBadges(List<List<UUID>> groups) {
        matchBadges.clear();
        Set<Integer> usedNumbers = new java.util.HashSet<>();
        int[] assignedNumbers = new int[groups.size()];

        // Preserve players' chosen colored banner slots first
        for (int i = 0; i < groups.size(); i++) {
            List<UUID> group = groups.get(i);
            if (group.isEmpty()) {
                continue;
            }
            UhcTeam team = playerTeams.get(group.getFirst());
            if (team != null && team.preferredSlot() > 0 && usedNumbers.add(team.preferredSlot())) {
                assignedNumbers[i] = team.preferredSlot();
            }
        }
        int nextFree = 1;
        for (int i = 0; i < groups.size(); i++) {
            int num = assignedNumbers[i];
            if (num <= 0) {
                while (!usedNumbers.add(nextFree)) {
                    nextFree++;
                }
                num = nextFree++;
            }
            NamedTextColor color = colorForSlot(num);
            MatchBadge badge = new MatchBadge(num, color, color.toString());
            for (UUID member : groups.get(i)) {
                matchBadges.put(member, badge);
            }
        }
        badgeVersion.incrementAndGet();
    }

    public int badgeVersion() {
        return badgeVersion.get();
    }

    public void bumpBadgeVersion() {
        badgeVersion.incrementAndGet();
    }

    public Optional<MatchBadge> badgeOf(UUID playerId) {
        return Optional.ofNullable(matchBadges.get(playerId));
    }

    public Map<UUID, MatchBadge> allBadges() {
        return Collections.unmodifiableMap(matchBadges);
    }

    public void clearMatchBadges() {
        if (!matchBadges.isEmpty()) {
            matchBadges.clear();
            badgeVersion.incrementAndGet();
        }
    }

    public void clearAutoFilledTeams() {
        synchronized (teamLock) {
            var it = teamsByKey.entrySet().iterator();
            while (it.hasNext()) {
                UhcTeam team = it.next().getValue();
                if (!team.isAutoFilled()) {
                    continue;
                }
                it.remove();
                for (UUID memberId : team.members()) {
                    playerTeams.remove(memberId, team);
                    teamChatToggled.remove(memberId);
                }
            }
            clearMatchBadges();
        }
    }

    public void clearAll() {
        synchronized (teamLock) {
            teamsByKey.clear();
            playerTeams.clear();
            pendingInvites.clear();
            teamChatToggled.clear();
            clearMatchBadges();
        }
    }
}
