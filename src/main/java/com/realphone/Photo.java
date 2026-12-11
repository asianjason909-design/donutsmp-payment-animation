package com.realphone;

import net.minecraft.resources.Identifier;

/** A photo taken with the phone. {@code file} is its name in the phone's private storage (null if it couldn't be saved). */
public record Photo(Identifier texture, int width, int height, String file) {}
