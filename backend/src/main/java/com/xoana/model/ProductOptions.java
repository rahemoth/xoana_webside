package com.xoana.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public record ProductOptions(
        @NotNull @Size(max = MAX_GROUPS) List<@NotNull @Valid Group> groups,
        @NotNull @Size(max = 64) List<@NotNull @Valid Rule> rules) {

    public static final int MAX_GROUPS = 16;
    public static final String ID_PATTERN = "[a-zA-Z0-9_-]{1,64}";
    public static final ProductOptions EMPTY = new ProductOptions(List.of(), List.of());

    public record Group(
            @NotBlank @Pattern(regexp = ID_PATTERN) String id,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 100) String nameEn,
            @NotEmpty @Size(max = 32) List<@NotNull @Valid Option> options) {}

    public record Option(
            @NotBlank @Pattern(regexp = ID_PATTERN) String id,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 100) String nameEn,
            @Pattern(regexp = "#[0-9a-fA-F]{6}") String color) {}

    // Matching all conditions blocks a selection unless the required option is present.
    public record Rule(
            @NotEmpty @Size(max = MAX_GROUPS) Map<@NotBlank String, @NotBlank String> when,
            @Valid Requirement require) {}

    public record Requirement(@NotBlank String groupId, @NotBlank String optionId) {}

    public record Selection(String groupId, String optionId, String groupName, String groupNameEn,
                            String optionName, String optionNameEn) {}

    public boolean hasValidReferences() {
        Map<String, Set<String>> optionsByGroup = new HashMap<>();
        for (Group group : groups) {
            Set<String> optionIds = new HashSet<>();
            for (Option option : group.options()) {
                if (!optionIds.add(option.id())) return false;
            }
            if (optionsByGroup.putIfAbsent(group.id(), optionIds) != null) return false;
        }
        for (Rule rule : rules) {
            if (!rule.when().entrySet().stream().allMatch(entry ->
                    optionsByGroup.getOrDefault(entry.getKey(), Set.of()).contains(entry.getValue()))) return false;
            Requirement require = rule.require();
            if (require != null && (rule.when().containsKey(require.groupId())
                    || !optionsByGroup.getOrDefault(require.groupId(), Set.of()).contains(require.optionId()))) return false;
        }
        return true;
    }

    public Optional<List<Selection>> select(Map<String, String> selected) {
        if (selected.size() != groups.size()) return Optional.empty();
        List<Selection> selections = new ArrayList<>();
        for (Group group : groups) {
            String optionId = selected.get(group.id());
            Option option = group.options().stream().filter(candidate -> candidate.id().equals(optionId))
                    .findFirst().orElse(null);
            if (option == null) return Optional.empty();
            selections.add(new Selection(group.id(), option.id(), group.name(), group.nameEn(),
                    option.name(), option.nameEn()));
        }
        for (Rule rule : rules) {
            boolean matches = rule.when().entrySet().stream()
                    .allMatch(entry -> entry.getValue().equals(selected.get(entry.getKey())));
            Requirement require = rule.require();
            if (matches && (require == null || !require.optionId().equals(selected.get(require.groupId())))) {
                return Optional.empty();
            }
        }
        return Optional.of(List.copyOf(selections));
    }
}
