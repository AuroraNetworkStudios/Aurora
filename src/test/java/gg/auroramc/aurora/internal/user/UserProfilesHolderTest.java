package gg.auroramc.aurora.internal.user;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class UserProfilesHolderTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    private YamlConfiguration switchProfile(YamlConfiguration data, UUID from, UUID to, UUID deleted) throws Exception {
        return UserProfilesHolder.switchProfile(data, from, to, "aurora/localization"::equals, id -> !id.equals(deleted));
    }

    @Test
    void everyProfileGetsItsOwnDataBack() throws Exception {
        var data = new YamlConfiguration();
        data.set("aurora/meta.coins", 5.0);
        data.set("aurora/localization.language", "fr");
        data.set("aurora/profiles.legacy", first.toString());

        data = switchProfile(data, first, second, null);
        assertFalse(data.contains("aurora/meta.coins"), "a new profile starts empty");
        assertEquals("fr", data.getString("aurora/localization.language"), "shared");
        data.set("aurora/meta.gems", 2.0);
        data.set("aurora/localization.language", "en");

        data = switchProfile(data, second, first, null);
        assertEquals(5.0, data.get("aurora/meta.coins"));
        assertFalse(data.contains("aurora/meta.gems"));
        assertEquals("en", data.getString("aurora/localization.language"));

        data = switchProfile(data, first, second, null);
        assertEquals(2.0, data.get("aurora/meta.gems"));
        assertFalse(data.contains("aurora/meta.coins"));
        assertEquals(second.toString(), data.getString("aurora/profiles.active"));
        assertEquals(first.toString(), data.getString("aurora/profiles.legacy"));
    }

    @Test
    void dataOfADeletedProfileCanBeDropped() throws Exception {
        var data = new YamlConfiguration();
        data.set("aurora/meta.coins", 5.0);
        data = switchProfile(data, first, second, first);
        assertFalse(data.saveToString().contains("coins"));
    }
}
