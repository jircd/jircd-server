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
package net.jircd.core.session.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jircd.core.session.ClientSession;
import net.jircd.core.session.UserMode;
import org.junit.jupiter.api.Test;

/**
 * Every way user {@code MODE} stops or skips a change, with the exact replies and resulting modes.
 */
class UserModeCommandExitsTest {

    private static final String ECHO = ":server MODE alice ";

    private final ClientSession alice = new HandlerHarness().register("alice");
    private final UserModeCommandHandler handler = new UserModeCommandHandler(() -> "server");

    private List<String> mode(String arguments) throws Exception {
        return RawReplies.run(handler, alice, "MODE " + arguments);
    }

    @Test
    void anUnknownFlagStopsAfterEchoingTheEarlierChanges() throws Exception {
        assertThat(mode("alice +izw"))
                .containsExactly(":server 501 alice :Unknown MODE flag", ECHO + "+i");
        assertThat(alice.userModes()).containsExactly(UserMode.INVISIBLE);
    }

    @Test
    void settingAModeThatIsNotClientSettableStopsAfterEchoingTheEarlierChanges() throws Exception {
        assertThat(mode("alice +iow"))
                .containsExactly(
                        ":server 481 alice :Permission Denied- You're not an IRC operator",
                        ECHO + "+i");
        assertThat(alice.userModes()).containsExactly(UserMode.INVISIBLE);
        assertThat(alice.isAdministrator()).isFalse();
    }

    @Test
    void anAlreadySetModeIsEchoedEvenWhenNotClientSettable() throws Exception {
        alice.grantAdministratorPrivilege();
        alice.setUserMode(UserMode.INVISIBLE);
        assertThat(mode("alice +oiw")).containsExactly(ECHO + "+oiw");
        assertThat(alice.userModes())
                .containsExactlyInAnyOrder(UserMode.OPERATOR, UserMode.INVISIBLE, UserMode.WALLOPS);
        assertThat(alice.isAdministrator()).isTrue();
    }

    @Test
    void removingOperatorRevokesThePrivilegeAndOtherModesAreCleared() throws Exception {
        alice.grantAdministratorPrivilege();
        alice.setUserMode(UserMode.INVISIBLE);
        assertThat(mode("alice -oiw")).containsExactly(ECHO + "-oiw");
        assertThat(alice.userModes()).isEmpty();
        assertThat(alice.isAdministrator()).isFalse();
    }

    @Test
    void aFirstChangeThatFailsProducesNoEcho() throws Exception {
        assertThat(mode("alice +zi")).containsExactly(":server 501 alice :Unknown MODE flag");
        assertThat(alice.userModes()).isEmpty();
    }

    @Test
    void theQueryListsTheModesInLetterOrder() throws Exception {
        alice.setUserMode(UserMode.WALLOPS);
        alice.setUserMode(UserMode.INVISIBLE);
        assertThat(mode("alice")).containsExactly(":server 221 alice +iw");
    }

    @Test
    void anotherUsersModesAreRefused() throws Exception {
        assertThat(mode("bob +i"))
                .containsExactly(":server 502 alice :Cannot change mode for other users");
        assertThat(alice.userModes()).isEmpty();
    }

    @Test
    void aMissingTargetGets461() throws Exception {
        assertThat(RawReplies.run(handler, alice, "MODE"))
                .containsExactly(":server 461 alice MODE :Not enough parameters");
        assertThat(alice.userModes()).isEmpty();
    }
}
