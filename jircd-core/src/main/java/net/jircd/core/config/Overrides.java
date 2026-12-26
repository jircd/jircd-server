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
package net.jircd.core.config;

/**
 * The settings taken from the environment, which win over the configuration file at startup and on
 * every reload (spec 019). Fixed for the life of the process. Not a record, so that its string form
 * carries no value: a variable may have been given a secret by mistake.
 */
public final class Overrides {

    private static final String SERVER_NAME_VARIABLE = "JIRCD_SERVER_NAME";
    private static final String LISTEN_PORT_VARIABLE = "JIRCD_LISTEN_PORT";
    private static final int MAX_PORT = 65_535;

    /** Nothing set. */
    public static final Overrides NONE = new Overrides(null, null);

    private final String serverName;
    private final Integer listenPort;

    private Overrides(String serverName, Integer listenPort) {
        this.serverName = serverName;
        this.listenPort = listenPort;
    }

    /**
     * The overrides of the two variables' values, each {@code null} or empty when the variable is
     * not set. An invalid value is refused with a message naming the variable and the rule, never
     * the value. The reply-size limits of the server name depend on other settings, so {@link
     * ConfigurationLoader} checks them.
     */
    public static Overrides of(String serverName, String listenPort) throws ConfigurationException {
        return new Overrides(serverNameOf(serverName), listenPortOf(listenPort));
    }

    /** The server name to use instead of the file's, or {@code null}. */
    public String serverName() {
        return serverName;
    }

    /** The port of the default plaintext listener, or {@code null}. */
    public Integer listenPort() {
        return listenPort;
    }

    /** Carries no value, and no object hash that a test for a leaked value could trip over. */
    @Override
    public String toString() {
        return "Overrides";
    }

    /** A refusal of the server name variable for the given reason. */
    static ConfigurationException refusedServerName(String rule) {
        return ConfigurationException.aboutVariable(SERVER_NAME_VARIABLE + " " + rule);
    }

    /** A refusal of the port variable for the given reason. */
    static ConfigurationException refusedListenPort(String rule) {
        return ConfigurationException.aboutVariable(LISTEN_PORT_VARIABLE + " " + rule);
    }

    private static boolean isUnset(String value) {
        return value == null || value.isEmpty();
    }

    private static String serverNameOf(String value) throws ConfigurationException {
        if (isUnset(value)) {
            return null;
        }
        if (!value.contains(".")) {
            throw refusedServerName("must contain a '.'");
        }
        if (value.startsWith(":") || value.codePoints().anyMatch(Overrides::isSpaceOrControl)) {
            throw refusedServerName(
                    "must not contain whitespace or control characters or start with ':'");
        }
        return value;
    }

    // isSpaceChar adds the no-break spaces that isWhitespace leaves out.
    private static boolean isSpaceOrControl(int codePoint) {
        return Character.isWhitespace(codePoint)
                || Character.isSpaceChar(codePoint)
                || Character.isISOControl(codePoint);
    }

    // Parsed by hand: Integer.parseInt takes signs and non-ASCII digits, and quotes the value in
    // its exception.
    private static Integer listenPortOf(String value) throws ConfigurationException {
        if (isUnset(value)) {
            return null;
        }
        int port = 0;
        for (int i = 0; i < value.length(); i++) {
            int digit = value.charAt(i) - '0';
            if (digit < 0 || digit > 9) {
                throw notAPort();
            }
            port = port * 10 + digit;
            // Checked at each digit, so a long value cannot overflow.
            if (port > MAX_PORT) {
                throw notAPort();
            }
        }
        return port;
    }

    private static ConfigurationException notAPort() {
        return refusedListenPort("must be a whole number from 0 to " + MAX_PORT);
    }
}
