package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service(Service.Level.APP)
@State(name = "KaryoForgeLanguagePacks", storages = @Storage(value = "karyoforge-language-packs.xml", roamingType = RoamingType.DISABLED))
public final class LanguagePackSettings implements PersistentStateComponent<LanguagePackSettings.Profiles> {
    private final Map<String, Profile> profiles = new LinkedHashMap<>();

    public static LanguagePackSettings getInstance() {
        return ApplicationManager.getApplication().getService(LanguagePackSettings.class);
    }

    public synchronized Profile profile(LanguagePack pack) {
        Profile stored = profiles.get(pack.key());
        return stored == null ? new Profile() : stored.copy();
    }

    synchronized void setProfile(LanguagePack pack, Profile profile) {
        profiles.put(pack.key(), profile.copy());
    }

    synchronized void setEnabled(LanguagePack pack, boolean enabled) {
        var profile = profile(pack);
        profile.enabled = enabled && !profile.executable.isBlank();
        setProfile(pack, profile);
    }

    @Override
    public synchronized @NotNull Profiles getState() {
        var state = new Profiles();
        profiles.forEach((key, value) -> state.entries.put(key, value.copy()));
        return state;
    }

    @Override
    public synchronized void loadState(@NotNull Profiles state) {
        profiles.clear();
        if (state.entries == null) return;
        state.entries.forEach((key, value) -> {
            if (key != null && value != null) profiles.put(key, value.copy());
        });
    }

    static @Nullable JsonObject parseObject(String text, String label) {
        if (text.isBlank()) return null;
        if (text.length() > 1_048_576) {
            throw new IllegalArgumentException(label + " must be at most 1 MiB.");
        }
        try (var reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            reader.setNestingLimit(64);
            var value = JsonParser.parseReader(reader);
            if (value.isJsonObject() && reader.peek() == JsonToken.END_DOCUMENT) {
                return value.getAsJsonObject();
            }
        } catch (IOException | RuntimeException error) {
            throw new IllegalArgumentException(label + " must be a valid JSON object.", error);
        }
        throw new IllegalArgumentException(label + " must be a valid JSON object.");
    }

    static Map<String, String> parseEnvironment(String text) {
        var object = parseObject(text, "Environment overrides");
        Map<String, String> variables = new LinkedHashMap<>();
        if (object == null) return variables;
        for (var entry : object.entrySet()) {
            var value = entry.getValue();
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Environment override values must be strings.");
            }
            variables.put(entry.getKey(), value.getAsString());
        }
        return variables;
    }

    public static final class Profiles {
        public Map<String, Profile> entries = new LinkedHashMap<>();
    }

    public static final class Profile {
        public boolean enabled;
        public String executable = "";
        public List<String> arguments = new ArrayList<>();
        public Map<String, String> environment = new LinkedHashMap<>();
        public String initializationOptions = "";
        public String serverSettings = "";
        public String serverWorkspaceRoot = "";

        boolean isConfigured() {
            return enabled && !executable.isBlank();
        }

        public void validate() {
            if (enabled) {
                try {
                    Path binary = Path.of(executable);
                    if (!binary.isAbsolute() || !Files.isRegularFile(binary)) {
                        throw new IllegalArgumentException("Select the absolute path of an installed executable.");
                    }
                } catch (InvalidPathException error) {
                    throw new IllegalArgumentException("Select a valid executable path.", error);
                }
            }
            if (arguments.size() > 256 || arguments.stream().anyMatch(arg -> arg == null || arg.indexOf('\0') >= 0)) {
                throw new IllegalArgumentException("Enter up to 256 literal arguments without NUL characters.");
            }
            for (var variable : environment.entrySet()) {
                String name = variable.getKey();
                String value = variable.getValue();
                if (name == null || name.isBlank() || name.indexOf('=') >= 0 || name.indexOf('\0') >= 0
                        || value == null || value.indexOf('\0') >= 0) {
                    throw new IllegalArgumentException("Environment overrides must have valid names and string values.");
                }
            }
            parseObject(initializationOptions, "Initialization options");
            parseObject(serverSettings, "Server settings");
            WorkspaceUriMapper.validateServerRoot(serverWorkspaceRoot);
        }

        public Profile copy() {
            var result = new Profile();
            result.enabled = enabled;
            result.executable = Objects.requireNonNullElse(executable, "");
            if (arguments != null) result.arguments.addAll(arguments);
            if (environment != null) result.environment.putAll(environment);
            result.initializationOptions = Objects.requireNonNullElse(initializationOptions, "");
            result.serverSettings = Objects.requireNonNullElse(serverSettings, "");
            result.serverWorkspaceRoot = Objects.requireNonNullElse(serverWorkspaceRoot, "");
            return result;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Profile profile && enabled == profile.enabled
                    && executable.equals(profile.executable) && arguments.equals(profile.arguments)
                    && environment.equals(profile.environment) && initializationOptions.equals(profile.initializationOptions)
                    && serverSettings.equals(profile.serverSettings) && serverWorkspaceRoot.equals(profile.serverWorkspaceRoot);
        }

        @Override
        public int hashCode() {
            return Objects.hash(enabled, executable, arguments, environment, initializationOptions, serverSettings, serverWorkspaceRoot);
        }
    }
}
