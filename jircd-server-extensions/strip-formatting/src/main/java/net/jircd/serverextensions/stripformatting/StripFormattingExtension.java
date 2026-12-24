/*
 * Copyright 2026 JIRCD Maintainers
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
 * implied. See the License for the specific language governing
 * permissions and limitations under the License.
 */
package net.jircd.serverextensions.stripformatting;

import java.util.Set;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;
import net.jircd.core.session.ChannelMode;
import net.jircd.core.session.GateAction;

/**
 * Contributes channel flag {@code +c}, which removes IRC formatting codes, bell and the ANSI escape
 * byte from {@code PRIVMSG} and {@code NOTICE} text. It holds no state, so it is safe to call from
 * any thread, also after {@link #stop()}.
 */
public final class StripFormattingExtension implements ServerExtension {

    private static final String ID = "strip-formatting";

    private static final ChannelMode STRIP_FORMATTING =
            new ChannelMode(ID, 'c', ChannelMode.Kind.BOOLEAN, Set.of(GateAction.SEND), ID);

    private static final char BOLD = 0x02;
    private static final char COLOUR = 0x03;
    private static final char HEX_COLOUR = 0x04;
    private static final char BELL = 0x07;
    private static final char RESET = 0x0F;
    private static final char MONOSPACE = 0x11;
    private static final char REVERSE = 0x16;
    private static final char ANSI_ESCAPE = 0x1B;
    private static final char ITALIC = 0x1D;
    private static final char STRIKETHROUGH = 0x1E;
    private static final char UNDERLINE = 0x1F;

    private static final int COLOUR_DIGITS = 2;
    private static final int HEX_COLOUR_DIGITS = 6;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<ChannelMode> contributedChannelModes() {
        return Set.of(STRIP_FORMATTING);
    }

    @Override
    public void start(ServerContext context) {
        // Nothing to start: stripping reads only the text it is given.
    }

    @Override
    public void stop() {
        // Nothing to release: there is no state.
    }

    @Override
    public String transformChannelMessage(ChannelMode mode, String text) {
        if (!STRIP_FORMATTING.equals(mode)) return text;
        int first = 0;
        while (first < text.length() && !isCode(text.charAt(first))) {
            first++;
        }
        if (first == text.length()) return text;
        StringBuilder plain = new StringBuilder(text.length()).append(text, 0, first);
        int at = first;
        while (at < text.length()) {
            char current = text.charAt(at++);
            switch (current) {
                case COLOUR -> at = afterColour(text, at);
                case HEX_COLOUR -> at = afterHexColour(text, at);
                default -> {
                    if (!isCode(current)) plain.append(current);
                }
            }
        }
        return plain.toString();
    }

    private static boolean isCode(char c) {
        return switch (c) {
            case BOLD,
                    COLOUR,
                    HEX_COLOUR,
                    BELL,
                    RESET,
                    MONOSPACE,
                    REVERSE,
                    ANSI_ESCAPE,
                    ITALIC,
                    STRIKETHROUGH,
                    UNDERLINE ->
                    true;
            default -> false;
        };
    }

    /** The index after the colour values at {@code from}: {@code N[N][,N[N]]}, or {@code from}. */
    private static int afterColour(String text, int from) {
        int foreground = afterDigits(text, from);
        if (foreground == from || !isComma(text, foreground)) return foreground;
        int background = afterDigits(text, foreground + 1);
        return background == foreground + 1 ? foreground : background;
    }

    private static int afterDigits(String text, int from) {
        int at = from;
        while (at < text.length() && at - from < COLOUR_DIGITS && isDigit(text.charAt(at))) {
            at++;
        }
        return at;
    }

    /** The index after the colour values at {@code from}: {@code RRGGBB[,RRGGBB]}, or from. */
    private static int afterHexColour(String text, int from) {
        if (!isHexColour(text, from)) return from;
        int foreground = from + HEX_COLOUR_DIGITS;
        return isComma(text, foreground) && isHexColour(text, foreground + 1)
                ? foreground + 1 + HEX_COLOUR_DIGITS
                : foreground;
    }

    private static boolean isHexColour(String text, int from) {
        if (from + HEX_COLOUR_DIGITS > text.length()) return false;
        for (int at = from; at < from + HEX_COLOUR_DIGITS; at++) {
            char c = text.charAt(at);
            if (!isDigit(c) && (c < 'a' || c > 'f') && (c < 'A' || c > 'F')) return false;
        }
        return true;
    }

    private static boolean isComma(String text, int at) {
        return at < text.length() && text.charAt(at) == ',';
    }

    /** ASCII only: other Unicode digits are text. */
    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
