package gg.auroramc.aurora.api.leaderboard;

import lombok.Getter;
import lombok.Setter;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

@Getter
@Setter
public class LbEntry {
    private final UUID uuid;
    private String name;
    private final String board;
    private double value;
    private long position;
    /**
     * The player's profile this is the value of, null without a profile plugin.
     */
    @Nullable
    private final UUID profile;
    @Nullable
    private final String profileName;

    public LbEntry(UUID uuid, String name, String board, double value, long position) {
        this(uuid, name, board, value, position, null, null);
    }

    public LbEntry(UUID uuid, String name, String board, double value, long position, @Nullable UUID profile, @Nullable String profileName) {
        this.uuid = uuid;
        this.name = name;
        this.board = board;
        this.value = value;
        this.position = position;
        this.profile = profile;
        this.profileName = profileName;
    }
}
