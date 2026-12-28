package gg.auroramc.aurora.internal.config;

import lombok.Getter;

import java.util.List;

@Getter
public class ProfilesConfig {
    private List<String> sharedData = List.of("aurora/localization");
    private Boolean deleteDataWithProfile = false;
}
