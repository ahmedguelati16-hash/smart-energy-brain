package com.smartenergybrain;

import java.util.Objects;

public final class Assertions {

    private Assertions() {}

    public static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static void assertFalse(boolean condition, String message) {
        if (condition) {
            throw new AssertionError(message);
        }
    }

    public static void assertEquals(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    public static void assertClose(double expected, double actual, double tol, String message) {
        if (Double.isNaN(actual) || Math.abs(expected - actual) > tol) {
            throw new AssertionError(message + " (expected=" + expected + " +/- " + tol + ", actual=" + actual + ")");
        }
    }

    public static void assertNotNull(Object obj, String message) {
        if (obj == null) {
            throw new AssertionError(message);
        }
    }
}
