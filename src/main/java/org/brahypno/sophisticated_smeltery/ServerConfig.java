package org.brahypno.sophisticated_smeltery;

import net.minecraftforge.common.ForgeConfigSpec;

public final class ServerConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue STACKED_MELTING;

    static {
        var builder = new ForgeConfigSpec.Builder();
        builder.push("melting");
        STACKED_MELTING = builder
                .comment("Melt up to one regular item stack per slot in a single heating cycle.",
                        "Only consume the amount whose output fits in the melting tank.")
                .define("stackedMelting", false);
        builder.pop();
        SPEC = builder.build();
    }

    private ServerConfig() { }
}
