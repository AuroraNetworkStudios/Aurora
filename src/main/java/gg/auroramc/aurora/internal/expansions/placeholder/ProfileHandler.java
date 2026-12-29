package gg.auroramc.aurora.internal.expansions.placeholder;

import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.placeholder.PlaceholderHandler;
import org.bukkit.entity.Player;

import java.util.List;

public class ProfileHandler implements PlaceholderHandler {
    @Override
    public String getIdentifier() {
        return "profile";
    }

    @Override
    public String onPlaceholderRequest(Player player, String[] args) {
        if (args.length != 1) return null;

        var profile = Aurora.getUserManager().getUser(player).getProfile();
        var provider = Aurora.getUserManager().getProfileProvider();

        return switch (args[0]) {
            case "id" -> profile != null ? profile.toString() : "";
            case "name" -> {
                var name = profile != null && provider != null ? provider.getName(profile) : null;
                yield name != null ? name : "";
            }
            default -> null;
        };
    }

    @Override
    public List<String> getPatterns() {
        return List.of("name", "id");
    }
}
