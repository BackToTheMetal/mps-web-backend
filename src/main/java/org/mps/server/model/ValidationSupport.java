package org.mps.server.model;

import java.util.List;
import java.util.UUID;

public final class ValidationSupport {
    private static final String QUALIFIED_NAME = "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*";

    private ValidationSupport() {
    }

    public static String requiredText(String input, String label, int maxLength) {
        if (input == null || input.isBlank() || input.length() > maxLength || input.indexOf('\0') >= 0) {
            throw new InvalidInputException(label + " must contain 1 to " + maxLength + " characters.");
        }
        return input.strip();
    }

    public static String uuid(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidInputException(label + " is required.");
        }
        try {
            return UUID.fromString(raw).toString();
        } catch (IllegalArgumentException invalid) {
            throw new InvalidInputException("Invalid " + label + ".", invalid);
        }
    }

    public static String qualifiedName(String value, String label) {
        final String trimmed = requiredText(value, label, 200);
        if (!trimmed.matches(QUALIFIED_NAME)) {
            throw new InvalidInputException(label + " must be a dot-separated MPS name.");
        }
        return trimmed;
    }

    public static String validFolder(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        final String path = input.strip();
        if (path.length() > 200 || path.indexOf('.') >= 0 || path.indexOf('\\') >= 0 || path.chars().anyMatch(Character::isISOControl)
                || List.of(path.split("/", -1)).stream().anyMatch(String::isBlank)) {
            throw new InvalidInputException("Use nonempty folder names separated by /, without dots or backslashes.");
        }
        return path;
    }

    public static String validBranchName(String input) {
        final String name = requiredText(input, "Branch name", 120);
        if (!name.matches("[a-zA-Z0-9][a-zA-Z0-9._/-]{0,119}") || name.endsWith("/") || name.endsWith(".") || name.contains("..") || name.contains("//") || name.contains("/.")) {
            throw new InvalidInputException("Use a valid Dolt branch name with letters, digits, dots, underscores, hyphens or slashes.");
        }
        return name;
    }
}
