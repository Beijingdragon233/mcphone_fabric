package com.november.mcphone.core;

/**
 * Pure-Java numeric clamping compatible with Java 17 through Java 25 and all
 * Minecraft versions (Minecraft 26.4 removed {@code Mth.clamp} in favor of
 * Java 21's {@code Math.clamp}, which throws if {@code min > max} and is not
 * available on Java 17 targets such as 1.20.1).
 */
public final class Clamp {

    private Clamp() {}

    public static int clamp(int value, int min, int max) {
        return Math.min(Math.max(value, min), max);
    }

    public static float clamp(float value, float min, float max) {
        return Math.min(Math.max(value, min), max);
    }

    public static double clamp(double value, double min, double max) {
        return Math.min(Math.max(value, min), max);
    }
}
