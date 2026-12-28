# The streaming half of Moonlight

This is what puts a gaming PC's picture on the TV and sends it what the controllers do. It is taken from
[Moonlight for Android](https://github.com/moonlight-stream/moonlight-android) 12.2 (commit `ac38957`), by Cameron Gutman and
Moonlight's other authors, under the GNU General Public License version 3. That's why the whole of Harbour is under it too: see
[LICENSE](../LICENSE).

None of Moonlight's own screens are here. Finding the PC, pairing with it and starting a game are Harbour's
(`core/…/Sunshine.kt`), and so is everything there is to see.

| What | From | Licence |
| --- | --- | --- |
| `src/main/java/com/limelight` | moonlight-android `ac38957` | GPL 3 |
| `src/main/jni/moonlight-core/*.c` | moonlight-android `ac38957` | GPL 3 |
| `…/moonlight-common-c` | moonlight-common-c `b9260364` | GPL 3 |
| `…/moonlight-common-c/enet` | Moonlight's ENet `dc2b340a` | MIT |
| `…/moonlight-common-c/nanors` | nanors `5c1685d9` | MIT |
| `…/mini-sps-patcher` | mini-sps-patcher `722bb752` | LGPL 2.1 |
| `src/main/java/org/cgutman/shieldcontrollerextensions` | ShieldControllerExtensions `48356a2` | MIT |
| Opus, OpenSSL and Expat | moonlight-mobile-deps `v4`, fetched when it's built and checked against a known checksum | their own |

Files changed for Harbour say so where they were. They are `ControllerHandler.java` (who is which player, and Harbour's menu),
`NvConnection.java` (the stream alone), `UsbDriverService.java`, `KeyboardTranslator.java`, `PreferenceConfiguration.java`,
`UiHelper.java` and `Android.mk`. Test suites, other build systems' files and documentation were left behind.

To take a newer Moonlight, copy the same files over these and put those changes back. The tests in
`app/src/test/…/PadsTest.kt` say whether every controller still gets through.
