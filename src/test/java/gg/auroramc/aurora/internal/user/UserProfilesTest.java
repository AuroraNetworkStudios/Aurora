package gg.auroramc.aurora.internal.user;

import gg.auroramc.aurora.api.user.ProfileProvider;
import gg.auroramc.aurora.api.user.UserDataHolder;
import gg.auroramc.aurora.api.user.UserLocalizationHolder;
import gg.auroramc.aurora.api.user.UserMetaHolder;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

public class UserProfilesTest {
    private static final Set<Class<? extends UserDataHolder>> HOLDERS = Set.of(UserMetaHolder.class, UserLocalizationHolder.class);
    private static final List<String> SHARED = List.of("aurora/localization");

    private final UUID player = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    // Simulates the stored files of YamlStorage
    private String own = "";
    private final Map<UUID, String> profiles = new HashMap<>();

    private InternalUser load() throws Exception {
        return load(SHARED);
    }

    private InternalUser load(List<String> shared) throws Exception {
        var stored = new HashMap<UUID, YamlConfiguration>();
        for (var entry : profiles.entrySet()) stored.put(entry.getKey(), parse(entry.getValue()));
        return UserProfiles.load(player, parse(own), stored, HOLDERS, shared);
    }

    private Set<UUID> save(InternalUser user) {
        var written = new HashSet<UUID>();
        var all = user.getProfiles();
        var removed = all.getRemoved();
        var claimedBy = all.getClaimedBy();
        profiles.keySet().removeAll(removed);
        for (var profileUser : all.getUsers()) {
            var profile = profileUser.getProfile();
            if (profile != null && !profileUser.isDirty()) continue;
            profileUser.getDataHolders().forEach(UserDataHolder::clearDirty);
            if (profile == null) {
                own = profileUser.serializeToString();
            } else {
                profiles.put(profile, profileUser.serializeToString());
                written.add(profile);
            }
        }
        all.saved(removed, claimedBy);
        assertFalse(all.hasChanges());
        return written;
    }

    private static YamlConfiguration parse(String data) throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(data);
        return yaml;
    }

    private InternalUser play(InternalUser user, UUID profile) {
        return user.getProfiles().switchTo(profile, null, SHARED);
    }

    private static <T extends UserDataHolder> T get(InternalUser user, Class<T> type) {
        var shared = user.getProfiles().getShared();
        return Stream.concat(user.getDataHolders().stream(), shared != null ? shared.getDataHolders().stream() : Stream.empty())
                .filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    private static double coins(InternalUser user) {
        return get(user, UserMetaHolder.class).getMeta("coins", 0);
    }

    private static void setCoins(InternalUser user, double coins) {
        assertTrue(get(user, UserMetaHolder.class).setMeta("coins", coins));
    }

    @Test
    void savedLikeBeforeWithoutProfiles() throws Exception {
        own = "aurora/meta:\n  coins: 5.0\nother/plugin:\n  a: 1\n";
        var user = load();
        assertNull(user.getProfile());
        setCoins(user, 6);
        save(user);
        assertEquals(6.0, parse(own).get("aurora/meta.coins"));
        assertEquals(1, parse(own).get("other/plugin.a"));
        assertFalse(parse(own).contains("aurora/profiles"));
        assertTrue(profiles.isEmpty());
    }

    @Test
    void firstProfileGetsTheOldData() throws Exception {
        own = "aurora/meta:\n  coins: 5.0\naurora/localization:\n  language: fr\nother/plugin:\n  a: 1\n";
        var user = load();
        assertSame(user, play(user, first), "the same data, so the same user");
        save(user);

        assertEquals(Set.of("aurora/localization", "aurora/profiles"), parse(own).getKeys(false));
        assertEquals("fr", parse(own).getString("aurora/localization.language"));
        assertEquals(5.0, parse(profiles.get(first)).get("aurora/meta.coins"));
        assertEquals(1, parse(profiles.get(first)).get("other/plugin.a"), "also of plugins that aren't installed");
        assertFalse(parse(profiles.get(first)).contains("aurora/localization"));

        user = load();
        assertEquals(first, user.getProfile());
        assertEquals(first, user.getProfiles().getLegacy());
        assertEquals(5, coins(user));
    }

    @Test
    void theProviderCanGiveTheOldDataToAnotherProfile() throws Exception {
        own = "aurora/meta:\n  coins: 5.0\n";
        var user = load();
        var played = user.getProfiles().switchTo(second, first, SHARED);
        assertEquals(second, played.getProfile());
        assertEquals(0, coins(played));
        assertEquals(first, user.getProfile());
        save(played);
        assertEquals(5, coins(play(load(), first)));
    }

    @Test
    void theOldDataIsNotGivenToADeletedProfile() throws Exception {
        own = "aurora/meta:\n  coins: 5.0\n";
        var deleted = new HashSet<UUID>();
        var provider = new ProfileProvider() {
            @Override
            public UUID getActiveProfile(UUID player) {
                return second;
            }

            @Override
            public UUID getLegacyProfile(UUID player) {
                return first;
            }

            @Override
            public String getName(UUID profile) {
                return profile.toString();
            }

            @Override
            public boolean isDeleted(UUID profile) {
                return deleted.contains(profile);
            }
        };
        assertEquals(first, Profiles.getLegacyProfile(provider, player));

        deleted.add(first);
        var legacy = Profiles.getLegacyProfile(provider, player);
        assertNull(legacy);
        var played = load().getProfiles().switchTo(second, legacy, SHARED);
        played.getProfiles().removeIf(provider::isDeleted);
        save(played);
        assertEquals(5, coins(load()));
        assertEquals(Set.of(second), profiles.keySet());
    }

    @Test
    void profilesAreKeptIfThePlayersOwnFileIsLost() throws Exception {
        var a = play(load(), first);
        setCoins(a, 5);
        var b = play(a, second);
        setCoins(b, 2);
        save(b);
        own = "";
        var user = play(load(), first);
        assertEquals(5, coins(user));
        save(user);
        assertEquals(5, coins(load()));
        assertEquals(2, coins(play(load(), second)));
    }

    @Test
    void everyProfileHasItsOwnUser() throws Exception {
        var a = play(load(), first);
        setCoins(a, 5);
        var b = play(a, second);
        assertNotSame(a, b);
        assertEquals(0, coins(b), "a new profile starts empty");
        setCoins(b, 2);
        // Late change through a reference to the previous user
        setCoins(a, 7);

        assertSame(a, play(b, first));
        assertSame(b, play(a, second));
        save(b);

        var loaded = load();
        assertEquals(second, loaded.getProfile(), "the one played last");
        assertEquals(2, coins(loaded));
        assertEquals(7, coins(play(loaded, first)));
    }

    @Test
    void onlyChangedProfilesAreSaved() throws Exception {
        var a = play(load(), first);
        setCoins(a, 5);
        var b = play(a, second);
        setCoins(b, 2);
        assertEquals(Set.of(first, second), save(b));

        play(b, first);
        assertTrue(a.getProfiles().hasChanges());
        assertEquals(Set.of(), save(a), "switching changes no profile's data");
        setCoins(b, 3);
        assertTrue(a.getProfiles().hasChanges(), "also one that isn't played");
        assertEquals(Set.of(second), save(a));
    }

    @Test
    void sharedDataIsTheSameInEveryProfile() throws Exception {
        var a = play(load(), first);
        var b = play(a, second);
        var language = get(b, UserLocalizationHolder.class);
        assertSame(language, get(a, UserLocalizationHolder.class));
        assertSame(b, language.getUser());
        language.setLocalization(Locale.FRENCH);
        play(b, first);
        assertSame(a, language.getUser());
        save(a);
        assertEquals(Locale.FRENCH, get(play(load(), second), UserLocalizationHolder.class).getLocalization());
    }

    @Test
    void changingWhatIsSharedDeletesNothing() throws Exception {
        var a = play(load(), first);
        setCoins(a, 5);
        get(a, UserLocalizationHolder.class).setLocalization(Locale.FRENCH);
        save(a);

        var user = load(List.of("aurora/meta"));
        assertEquals(0, coins(user));
        setCoins(user, 1);
        save(user);

        user = load();
        assertEquals(5, coins(user));
        assertEquals(Locale.FRENCH, get(user, UserLocalizationHolder.class).getLocalization());
    }

    @Test
    void aSaveFromBeforeTheFirstProfileDoesNotCountForIt() throws Exception {
        var user = load();
        var all = user.getProfiles();
        var removed = all.getRemoved();
        var claimedBy = all.getClaimedBy();
        play(user, first);
        all.saved(removed, claimedBy);
        assertEquals(first, all.getClaimedBy());
        save(user);
        assertNull(all.getClaimedBy());
    }

    @Test
    void deletedProfilesAreDeletedFromTheStorage() throws Exception {
        var a = play(load(), first);
        setCoins(a, 5);
        var b = play(a, second);
        setCoins(b, 2);
        save(b);

        b.getProfiles().removeIf(second::equals);
        assertFalse(b.getProfiles().hasChanges(), "not the one they play");
        b.getProfiles().removeIf(first::equals);
        assertFalse(a.isLoaded(), "nothing can change it anymore");
        assertTrue(b.getProfiles().hasChanges());
        save(b);
        assertEquals(Set.of(second), profiles.keySet());
        assertEquals(2, coins(load()));
        assertEquals(0, coins(play(load(), first)));
    }

    @Test
    void aUserThatWasThereBeforeTheDataLoadedGetsAllOfIt() throws Exception {
        var a = play(load(), first);
        setCoins(a, 5);
        var b = play(a, second);
        setCoins(b, 2);
        save(b);

        var early = new InternalUser(player, false);
        early.initData(null, HOLDERS);
        load().getProfiles().replaceCurrent(early);
        assertEquals(second, early.getProfile());
        assertEquals(2, coins(early));
        assertSame(early, play(play(early, first), second));
        setCoins(early, 3);
        save(early);
        assertEquals(3, coins(load()));
    }
}
