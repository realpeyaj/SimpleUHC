package dev.uhcroyale.match;

public enum MatchPhase {
    LOBBY("Lobby"),
    PREPARING("Preparing"),
    SCATTERING("Scattering"),
    GRACE("Grace"),
    PVP("PvP"),
    MEETUP("Meetup"),
    DEATHMATCH("Deathmatch"),
    ENDED("Ended");

    private final String label;

    MatchPhase(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean isActiveMatch() {
        return this == SCATTERING || this == GRACE || this == PVP || this == MEETUP || this == DEATHMATCH;
    }
}
