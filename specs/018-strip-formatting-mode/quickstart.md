# Quickstart: Strip Formatting Mode (+c)

Contract: [contracts/strip-formatting.md](contracts/strip-formatting.md). These commands run once the tasks are implemented.

## Scoped checks

```bash
./gradlew :jircd-server-extensions:strip-formatting:test
./gradlew :jircd-core:test --tests '*MessageDeliveryTest' --tests '*ExtensionRegistryTest'
./gradlew :jircd-integration-tests:test --tests '*StripFormattingModeTest'
./gradlew build
```

## Socket walkthrough

1. Add `server-extensions: {strip-formatting: enabled}` to a local configuration and start the server.
2. Register two clients. `005` shows `c` in the last group of `CHANMODES`.
3. Both join `#t`; the first is operator and sends `MODE #t +c`.
4. The second sends `PRIVMSG #t :` with bold and colour codes: the first receives the plain text.
5. The second sends a message of codes only: it gets `412`, the first receives nothing.
6. Set `strip-formatting: disabled` (deleting the line changes nothing on reload) and reload: the formatted message arrives unchanged and `MODE #t` omits `c`.
7. Enable and reload: it is stripped again without setting the mode.

## Performance

```bash
./gradlew :jircd-server-extensions:strip-formatting:loadTest
./gradlew :jircd-integration-tests:loadTest --tests '*CapabilityFanoutLoadTest' --tests '*Story1DeliveryLatencyLoadTest'
```

Run the second command before and after the change on the same machine; see the budget in [research.md](research.md) §11.
