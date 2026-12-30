---
order: 13
---

# Profiles

Guide to separate player data for every profile

Since version 3.1.0 Aurora can store separate data for every profile of a player. This works for every Aurora plugin, so each profile has its own item stash, meta values, levels, quests, collections and leaderboard entries.

Aurora doesn't have profiles on its own. You need a profile plugin that supports Aurora. If you are a developer, see [API Usage](#api-usage) on how to add support to your plugin.

# Configuration

You can find these options in `config.yml`:

```yaml
profiles:
  shared-data:
    - "aurora/localization"
  delete-data-with-profile: true
```

`shared-data` - data that is shared between all profiles of a player. Use the same keys that you can see in the userdata files, for example `aurora/meta` for the meta values or `aurora/stash` for the item stash. By default only the selected language (`aurora/localization`) is shared. Changing this won't migrate the existing data of the profiles.

`delete-data-with-profile` - whether to permanently delete the data of a profile when the profile is deleted. If the player is offline, the data is deleted when they join the next time. (default `true`)

# Existing player data

When a player uses profiles for the first time, their existing data and leaderboard entries are assigned to one of their profiles. This is the first active profile, unless the profile plugin chooses another one. Every other profile starts with empty data.

With `yaml` storage, the shared data stays in `userdata/<player uuid>.yml` and every profile has its own file in `userdata/<player uuid>/<profile id>.yml`.

If you remove the profile plugin later, players will continue with the data of their last active profile.

# Placeholders

- `%aurora_profile_name%` - Name of the player's active profile. Empty if there isn't any.
- `%aurora_profile_id%` - ID of the player's active profile. Empty if there isn't any.
- `%aurora_lb_<board>_profile_<position>%` - Name of the profile on the given position of the leaderboard.

Every profile has its own leaderboard entry, so the same player can be on a leaderboard multiple times. See [Placeholders](Placeholders.md) for the other leaderboard placeholders.

# API Usage

You can add support to your own profile plugin by implementing `ProfileProvider`. You can view how to add Aurora to your project in the [README](https://github.com/AuroraNetworkStudios/Aurora#include-it-in-your-project).

## Create a provider

Only `getActiveProfile` is required. In this example `ProfileStorage` is a class of your own plugin.

```java
import gg.auroramc.aurora.api.user.ProfileProvider;

public class MyProfileProvider implements ProfileProvider {
    private final ProfileStorage storage;

    public MyProfileProvider(ProfileStorage storage) {
        this.storage = storage;
    }

    // The active profile of an online player.
    // If you return null, the last active profile is used until you switch to another one.
    @Override
    public UUID getActiveProfile(UUID player) {
        return storage.getActiveProfile(player);
    }

    // The profile that gets the existing data of the player.
    // If you return null, it will be the first active profile.
    @Override
    public UUID getLegacyProfile(UUID player) {
        return storage.getOldestProfile(player);
    }

    // Used in placeholders and leaderboards
    @Override
    public String getName(UUID profile) {
        return storage.getName(profile);
    }

    // Return true only if you know that the profile was deleted
    @Override
    public boolean isDeleted(UUID profile) {
        return storage.isDeleted(profile);
    }
}
```

> [!WARNING]
> These methods can be called from any thread and they must not block. Don't load anything from a file or a database in them.

> [!WARNING]
> When `isDeleted` returns `true`, the data of the profile is permanently deleted (unless `delete-data-with-profile` is disabled). If the profile is unknown or your plugin hasn't loaded it yet, return `false`.

## Register the provider

Register it before players join, so in your plugin's `onEnable`:

```java
AuroraAPI.setProfileProvider(new MyProfileProvider(storage));
```

Your plugin has to be enabled after Aurora, so declare a dependency on it in your `plugin.yml`. `aurora-api` tells Aurora which version of the API your plugin was made for. Without it, Aurora will log an error on startup.

```yaml
depend:
  - Aurora
aurora-api: 3
```

## Switch and delete profiles

You have to tell Aurora when an online player switches to another profile. `getActiveProfile` must already return the new profile at this point.

```java
AuroraAPI.getUserManager().switchProfile(player.getUniqueId(), profileId);
```

Every profile is loaded when the player joins, so the data of the new profile is available immediately.

When a profile is deleted, `isDeleted` must return `true` for it before you call this:

```java
AuroraAPI.getUserManager().removeProfile(player.getUniqueId(), profileId);
```

This removes the profile from the leaderboards as well. If it is still the active profile of the player, its data is deleted when they switch to another one or join the next time.

## Support profiles in other plugins

Plugins that store their data in Aurora don't have to do anything to support profiles, except for these:

- Every profile has its own `AuroraUser`. Don't store it for later use, get it with `AuroraAPI.getUser(uuid)` when you need it.
- When a player switches to another profile, `AuroraUserUnloadedEvent` is called with the previous user, then `AuroraUserLoadedEvent` with the new one. If you keep anything in memory based on the player's data, update it in these events.
- `AuroraUser.getProfile()` and `LbEntry.getProfile()` return the ID of the profile, or `null` if the player doesn't have any.
- If your `UserDataHolder` handles profiles on its own, override `isProfileAware()` and return `true`. In this case there will be only one instance of it for all profiles of the player.