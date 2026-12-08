package org.mps.server.model;

import java.util.function.Function;

final class Enums {
    private Enums() {
    }

    static <E extends Enum<E>> E fromWire(Class<E> type, Function<E, String> wire, String value) {
        if (value != null) {
            for (final E constant : type.getEnumConstants()) {
                if (wire.apply(constant).equals(value)) {
                    return constant;
                }
            }
        }
        throw new IllegalArgumentException("Unknown " + type.getSimpleName() + " value: " + value);
    }
}
