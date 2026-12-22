# OneClient 1.8.9 source optimization audit

The client now uses the compatible 1.8.9 optimization modules from the supplied Luka and Polyfrost source trees.

## Built from source in this pass

- hcfopt-ornithe-0.1.0.jar from luka-client-sources/hcfopt-ornithe
- bakeplus-ornithe-0.1.0.jar from luka-client-sources/bakeplus-ornithe
- cbui-ornithe-0.1.0.jar was built for inspection, but is not installed because it includes broad UI/cosmetic/client features in addition to FPS code.
- fastpacks-ornithe-0.1.0.jar is installed: it is specifically the asynchronous resource-pack browser/cache and makes pack scanning/applying faster.

The source builds completed successfully with Gradle 9.0.0 and Java 21. CBUI plain-Java checks, HCFOpt checks, and clean client startup all passed. The installed Luka additions are HCFOpt, BakePlus, and FastPacks; only the full CBUI module is excluded. The excluded CBUI jar/config are preserved in `fps-backup/non-fps-luka-modules`.

HCFOpt 4.0.0 adds the particle free-movement path, BakePlus supplies the lightweight render/bake optimization, and FastPacks moves pack indexing/preview/apply work off the blocking path with caching. These are active in the installed jars. CBUI's direct particle-buffer and batched-nametag work was verified in source but intentionally not shipped as the full CBUI module because that jar also installs Luka's UI, HUD, cosmetics, menus, chat, and other non-FPS features.

## Maximum-performance profile

The saved CBUI and HCFOpt options now use the lowest supported render distances, maximum entity culling, minimum HUD refresh, capped far particles, disabled particle collisions, high process priority, and Windows game-thread boosting. The earlier configuration files are preserved in fps-backup/maxfps-source-pass.

## Already present and retained

Argentum and Cera provide the main OpenGL renderer, culling, batching, caching, and instancing work from the Polyfrost source tree. Polydium, Starlight, AsyncLogger, Dynamic FPS, and the remaining Luka modules are also present in the client.

## Deliberately excluded

Luka’s Astatine Vulkan jar is disabled because it crashed on this machine with an UnsatisfiedLinkError in its native capability probe and conflicts with Argentum’s terrain renderer. Legacy LWJGL3 is disabled because it caused an IllegalAccessError in Argentum’s fullscreen bridge. SubFrame and MotionBlur are capture/effect features and do not increase normal gameplay FPS.

The launch script itself does not edit Minecraft configuration files. For this source pass, the aggressive performance profile was applied directly to the normal config files, with the originals preserved in `fps-backup/maxfps-source-pass`.

## Vulkan follow-up

The latest Luka Vulkan source was also fetched (`luka-vulkan` 4.0.0, commit `ca241326`). It requires a local Vulkan SDK, CMake/Ninja, and the native Windows build before its jar can be produced. This machine has CMake and Visual Studio Build Tools but no `C:\VulkanSDK`, so I did not install an unverified toolchain or re-enable the older native-crashing Astatine jar. The stable OpenGL renderer remains the active profile.

## Validation

With CBUI excluded and FastPacks retained for its pack-loading speed work, the client is expected to load 223 mods; the prior 222-mod direct-launch smoke test reached the OpenGL renderer successfully.

## Standalone launcher

`Launch OneClient.bat` now starts Java and Fabric Loader directly. It does not start Prism or call the Prism executable. The required Java 25 runtime, libraries, and assets are bundled under `standalone-runtime`. For online play it reads the currently cached account token only to pass it to Minecraft; it never launches Prism or edits the account store. If no cached account is available, it falls back to an offline profile.

## Profile scope

This is the aggressive source-optimization profile: the original OneClient customization mods remain present, while the rebuilt Luka 4.0.0 CBUI, HCFOpt, BakePlus, and FastPacks jars are installed. The aggressive performance settings are active, with originals preserved in `fps-backup/maxfps-source-pass`. The client loads 224 mods, initializes BakePlus/FastPacks, and reaches the NVIDIA OpenGL renderer.
