package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Pattern;

/** Maps protocol paths between two names for the same workspace. */
final class WorkspaceUriMapper {
    private static final Set<String> URI_FIELDS = Set.of(
            "uri", "rootUri", "targetUri", "oldUri", "newUri", "scopeUri", "documentUri", "baseUri");
    private static final Pattern WINDOWS_DEVICE = Pattern.compile("(?i:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])");

    private final String localRoot;
    private final String serverRoot;
    private final boolean windows;

    WorkspaceUriMapper(Path localRoot, String serverRoot) {
        validateServerRoot(serverRoot);
        URI local = localRoot.toAbsolutePath().normalize().toUri();
        if (serverRoot.isBlank() || local.getAuthority() != null || local.getPath() == null) {
            throw new IllegalArgumentException("Workspace mapping requires a local folder and a POSIX server root.");
        }
        this.localRoot = withoutTrailingSlash(local.getPath());
        this.serverRoot = withoutTrailingSlash(serverRoot);
        windows = localRoot.getFileSystem().getSeparator().equals("\\");
    }

    static void validateServerRoot(String root) {
        if (root.isEmpty()) return;
        String path = withoutTrailingSlash(root);
        if (!path.startsWith("/") || path.equals("/") || root.contains("//")
                || !safeSegments(path, false)) {
            throw new IllegalArgumentException("Enter an absolute POSIX server folder, such as /workspace.");
        }
    }

    JsonElement rewrite(JsonElement value, boolean toClient) {
        return rewrite(value, "", toClient);
    }

    private JsonElement rewrite(JsonElement value, String field, boolean toClient) {
        if (value.isJsonObject()) {
            var result = new JsonObject();
            for (var entry : value.getAsJsonObject().entrySet()) {
                String key = entry.getKey();
                result.add(field.equals("changes") ? mapUri(key, toClient) : key,
                        rewrite(entry.getValue(), key, toClient));
            }
            return result;
        }
        if (value.isJsonArray()) {
            var result = new JsonArray();
            for (JsonElement child : value.getAsJsonArray()) result.add(rewrite(child, field, toClient));
            return result;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            if (URI_FIELDS.contains(field)) return new JsonPrimitive(mapUri(value.getAsString(), toClient));
            if (field.equals("rootPath")) return new JsonPrimitive(mapRootPath(value.getAsString(), toClient));
        }
        return value;
    }

    String mapUri(String text, boolean toClient) {
        try {
            URI uri = new URI(text);
            String path = uri.getPath();
            if (!"file".equalsIgnoreCase(uri.getScheme()) || uri.getAuthority() != null || path == null) return text;
            String mapped = mapPath(path, toClient);
            if (mapped.equals(path)) return text;
            String result = new URI("file", "", mapped, null, null).toASCIIString();
            if (uri.getRawQuery() != null) result += "?" + uri.getRawQuery();
            if (uri.getRawFragment() != null) result += "#" + uri.getRawFragment();
            return result;
        } catch (URISyntaxException invalid) {
            return text;
        }
    }

    private String mapRootPath(String text, boolean toClient) {
        String path = text;
        if (windows && !toClient) {
            path = text.replace('\\', '/');
            if (isDrivePath(path)) path = "/" + path;
        }
        String mapped = mapPath(path, toClient);
        if (mapped.equals(path)) return text;
        if (windows && toClient && isDrivePath(mapped.substring(1))) {
            return mapped.substring(1).replace('/', '\\');
        }
        return mapped;
    }

    private String mapPath(String path, boolean toClient) {
        String source = toClient ? serverRoot : localRoot;
        String destination = toClient ? localRoot : serverRoot;
        boolean insensitive = windows && !toClient;
        if (!path.regionMatches(insensitive, 0, source, 0, source.length())) return path;
        if (path.length() == source.length()) return destination;

        int boundary = source.equals("/") ? 0 : source.length();
        if (path.charAt(boundary) != '/') return path;
        String suffix = path.substring(boundary);
        if (!safeSegments(suffix, windows)) return path;
        return destination.equals("/") ? suffix : destination + suffix;
    }

    private static boolean safeSegments(String path, boolean windows) {
        if (path.indexOf('\\') >= 0 || path.codePoints().anyMatch(Character::isISOControl)) return false;
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")) return false;
            if (windows && !segment.isEmpty()) {
                if (segment.endsWith(".") || segment.endsWith(" ")
                        || segment.chars().anyMatch(c -> "<>:\"|?*".indexOf(c) >= 0)) return false;
                int extension = segment.indexOf('.');
                String stem = extension < 0 ? segment : segment.substring(0, extension);
                if (WINDOWS_DEVICE.matcher(stem.stripTrailing()).matches()) return false;
            }
        }
        return !path.contains("//");
    }

    private static boolean isDrivePath(String path) {
        return path.length() >= 2 && path.charAt(1) == ':' &&
                ((path.charAt(0) >= 'A' && path.charAt(0) <= 'Z') || (path.charAt(0) >= 'a' && path.charAt(0) <= 'z'));
    }

    private static String withoutTrailingSlash(String path) {
        return path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}
