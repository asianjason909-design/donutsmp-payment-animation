package com.donutpay.payanim;

import java.util.function.Consumer;

/** The 13 payment tiers: $1-$9, $10, $100, $1K, ... $100B, $1T. */
final class Tiers {
    record Tier(String name, String range, int duration, Consumer<Ctx> scene) {}

    static final Tier[] ALL = {
        new Tier("Coin Pop",        "up to $9.99", 30,  Scenes::coinPop),
        new Tier("Confetti Pop",    "$10+",        40,  Scenes::confetti),
        new Tier("Gold Fountain",   "$100+",       60,  Scenes::fountain),
        new Tier("Golden Ripples",  "$1K+",        70,  Scenes::goldenRings),
        new Tier("Double Helix",    "$10K+",       80,  Scenes::helix),
        new Tier("Money Rain",      "$100K+",      100, Scenes::moneyRain),
        new Tier("Firework Show",   "$1M+",        120, Scenes::fireworkShow),
        new Tier("Lightning Crown", "$10M+",       90,  Scenes::lightningCrown),
        new Tier("Portal Vortex",   "$100M+",      110, Scenes::portalVortex),
        new Tier("Supernova",       "$1B+",        120, Scenes::supernova),
        new Tier("Galaxy",          "$10B+",       160, Scenes::galaxyScene),
        new Tier("Phoenix",         "$100B+",      140, Scenes::phoenix),
        new Tier("Big Bang",        "$1T",         320, Scenes::bigBang),
    };

    private Tiers() {}
}
