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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import net.jircd.core.session.ChannelMode;
import net.jircd.core.session.GateAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class StripFormattingExtensionTest {

    private static final ChannelMode C =
            new ChannelMode(
                    "strip-formatting",
                    'c',
                    ChannelMode.Kind.BOOLEAN,
                    Set.of(GateAction.SEND),
                    "strip-formatting");

    private final StripFormattingExtension extension = new StripFormattingExtension();

    private String strip(String text) {
        return extension.transformChannelMessage(C, text);
    }

    /** Expands {@code <XX>} into the byte with that hexadecimal value. */
    private static String bytes(String notation) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < notation.length(); i++) {
            if (notation.charAt(i) == '<') {
                text.append((char) Integer.parseInt(notation.substring(i + 1, i + 3), 16));
                i += 3;
            } else {
                text.append(notation.charAt(i));
            }
        }
        return text.toString();
    }

    @Test
    void contributesTheFlagOfTheDataModel() {
        assertThat(extension.id()).isEqualTo("strip-formatting");
        assertThat(extension.extensionPoint()).isNull();
        assertThat(extension.contributedChannelModes()).containsExactly(C);
        assertThat(extension.contributedUserModes()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0x02, 0x03, 0x04, 0x07, 0x0F, 0x11, 0x16, 0x1B, 0x1D, 0x1E, 0x1F})
    void removesEachCodeWhereverItStands(int code) {
        String byteText = Character.toString(code);

        assertThat(strip(byteText + "ab")).isEqualTo("ab");
        assertThat(strip("a" + byteText + "b")).isEqualTo("ab");
        assertThat(strip("ab" + byteText)).isEqualTo("ab");
        assertThat(strip(byteText)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            ignoreLeadingAndTrailingWhitespace = false,
            value = {
                "<02>hi<0F> there |hi there ",
                "<03>04,12red|red",
                "<03>123|3",
                "<03>04,hello|,hello",
                "<03>,5|,5",
                "<03>4,5x|x",
                "<03>12,345|5",
                "<04>FF0000,00ff00x|x",
                "<04>FF00 x|FF00 x",
                "<04>FF0000,00x|,00x",
                "<04>abcdef0|0",
                "<04>GGGGGG|GGGGGG",
                "<03><02>12|12",
                "ding<07>|ding",
                "<1B>[31mred|[31mred"
            })
    void removesTheColourValuesWithTheirCode(String input, String expected) {
        assertThat(strip(bytes(input))).isEqualTo(expected);
    }

    @Test
    void onlyAsciiDigitsAreColourValues() {
        // Arabic-Indic and fullwidth digits, which Character.isDigit accepts.
        assertThat(strip(bytes("<03>") + "\u0661\uFF11x")).isEqualTo("\u0661\uFF11x");
        assertThat(strip(bytes("<04>") + "\uFF21\uFF21\uFF21\uFF21\uFF21\uFF21"))
                .isEqualTo("\uFF21\uFF21\uFF21\uFF21\uFF21\uFF21");
    }

    @Test
    void keepsCtcpFramingOtherControlBytesNonAsciiTextAndTrailingSpaces() {
        String text = bytes("<01>ACTION <06><17><09> h\u00e9 😀  <01>  ");

        assertThat(strip(text)).isSameAs(text);
        assertThat(strip(bytes("<01>ACTION <02>waves<01>")))
                .isEqualTo(bytes("<01>ACTION waves<01>"));
    }

    @Test
    void returnsTheSameInstanceWhenThereIsNothingToRemove() {
        String text = "plain text ";

        assertThat(strip(text)).isSameAs(text);
    }

    @Test
    void ignoresAnotherMode() {
        ChannelMode other =
                new ChannelMode(
                        "other", 'x', ChannelMode.Kind.BOOLEAN, Set.of(GateAction.SEND), "other");
        String text = bytes("<02>bold");

        assertThat(extension.transformChannelMessage(other, text)).isSameAs(text);
    }
}
