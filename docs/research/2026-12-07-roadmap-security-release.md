# 123Map: F-Droid, Google Play, security hardening, performance and security tooling

Research date: 2026-12-07. Scope: 123Map v1.0.0 (`app.map123`, GPL-3.0-or-later, minSdk 26, targetSdk 36, AGP 8.11.1, Kotlin 2.2.0, MapLibre Android 11.13.5, CameraX 1.4.2, JitPack only for `com.github.mik3y:usb-serial-for-android`).

Grounding files read: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `feature/*/src/main/AndroidManifest.xml`, `gradle/libs.versions.toml`, `settings.gradle.kts`, `docs/ROADMAP.md`, `docs/RELEASING.md`, `.github/workflows/ci.yml`, `docker/android.Dockerfile`, plus spot checks of `UpdateCheck.kt`, `NtripClient.kt`, `SecretBox.kt`, `TileDownloader.kt`, `InternalGnssSource.kt` and the sensor registrations.

Every external claim has its source URL inline. Where I could not reach or find a primary source, the text says so.

---

## Key findings

- **F-Droid is feasible, with two code changes first.**
  - The daily GitHub update check runs by default. F-Droid lists "checking for updates without your knowledge or permission" under the **Tracking** anti-feature, unless the check is opt-in and off by default ([Anti-Features](https://f-droid.org/docs/Anti-Features/)).
  - The in-app "download the APK" offer falls under the inclusion rule that apps must not fetch executable binaries without explicit, easy-to-decline consent ([Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/)).
  - Fix: an `fdroid` build flavour with the update check compiled out.
  - JitPack is an allowed Maven source ([Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/)).
- **Reproducible builds have a toolchain catch.** F-Droid can publish your own developer-signed APK if its rebuild matches byte for byte (`Binaries` + `AllowedAPKSigningKeys`). It warns that `apksigner` from build-tools **35.0.0-rc1 or later** makes APKs that `apksigcopier` cannot verify, and recommends 34 "for now". 123Map's Docker image installs build-tools 36.0.0 and 35.0.0 ([Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/); `docker/android.Dockerfile`). Baseline profiles and resource shrinking are also listed as sources of non-determinism.
- **F-Droid publishes 24–48 hours after the merge request is merged**, if the build works. Review time before the merge is not documented ([Quick Start Guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)).
- **Android developer verification matters in Indonesia now.**
  - Since **30 Sep 2026**, certified devices in Brazil, **Indonesia**, Singapore and Thailand verify installs from participating stores (Google Play, Samsung, Xiaomi, OPPO, vivo, Honor, Transsion).
  - Google says it will expand verification "globally for all apps on certified Android devices in 2027".
  - Unregistered apps can still be installed through the "advanced flow" ([developer-verification](https://developer.android.com/developer-verification), [guides](https://developer.android.com/developer-verification/guides.md.txt)).
  - Open-source apps can register their package name and key fingerprints, including a repository's re-signing key ([open-source registration](https://developer.android.com/developer-verification/guides/open-source-app-registration)).
  - F-Droid publicly opposes the programme ([F-Droid open letter, 2026-02-24](https://f-droid.org/2026/02/24/open-letter-opposing-developer-verification.html)).
- **Google Play, new personal account:**
  - **Closed test:** at least 12 testers opted in continuously for 14 days before you can apply for production. Review "usually takes seven days or less" ([Play Help 14151465](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en)).
  - **Target API:** 36 is required from **31 Aug 2026** ([target-sdk](https://developer.android.com/google/play/requirements/target-sdk)). 123Map already meets it.
  - **Format:** AAB is mandatory for new apps ([app-bundle](https://developer.android.com/guide/app-bundle)).
  - **Signing:** new apps get Google-generated signing keys by default. Supply your own key before open testing or production, or Play-installed copies cannot update from GitHub or F-Droid builds ([Play Help 9842756](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en)).
- **The Play build must not update itself.** Play policy says an app "may not modify, replace, or update itself using any method other than Google Play's" update mechanism ([Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379?hl=en)). The policy does not explicitly cover linking to an outside APK (unverified). Compile the update check out of the Play flavour as well.
- **Play declarations 123Map will need:**
  - Foreground-service types `location` and `dataSync`, each with a description, user impact and a demo video ([Play Help 13392821](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en)).
  - The new **precise location declaration**: available Dec 2026, compliance mandatory 27 Jan 2027 ([Play Help 17033915](https://support.google.com/googleplay/android-developer/answer/17033915?hl=en)).
  - The Data safety form and a privacy policy ([Play Help 10787469](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en)).
  - No background-location declaration while the manifest has no `ACCESS_BACKGROUND_LOCATION` ([Play Help 9799150](https://support.google.com/googleplay/android-developer/answer/9799150?hl=en)).
- **16 KB pages:** Play blocks updates that lack 16 KB support from **1 Feb 2027**, for apps targeting 35 or higher ([page-sizes](https://developer.android.com/guide/practices/page-sizes)). MapLibre added 16 KB support in android-v11.5.0 ([release](https://github.com/maplibre/maplibre-native/releases/tag/android-v11.5.0)), and 123Map uses 11.13.5. Confirm with `zipalign -c -P 16 -v 4`.
- **Biggest security gap: NTRIP is plaintext.** `NtripClient` uses a raw `java.net.Socket` and sends `Authorization: Basic` plus the rover GGA position in cleartext. Network Security Config cannot block this, because "there's no expectation that the `Socket` API will honor this flag" ([NetworkSecurityPolicy](https://developer.android.com/reference/android/security/NetworkSecurityPolicy)). Mitigations: optional TLS to casters that support it, and a clear warning in the UI. The password is already sealed with Android Keystore and kept out of backups (`SecretBox.kt`, `data_extraction_rules.xml`), which matches Google guidance ([keystore](https://developer.android.com/privacy-and-security/keystore), [backup best practices](https://developer.android.com/privacy-and-security/risks/backup-best-practices)).
- **Obfuscation buys almost nothing here.** The source is public under the GPL. OWASP MASVS calls obfuscation "defense-in-depth". It says obfuscation "must not be used as a substitute for proper security architecture", and for public-interest apps it recommends "open source distribution of source code for independent audits" ([MASVS-RESILIENCE source](https://raw.githubusercontent.com/OWASP/masvs/master/Document/11-MASVS-RESILIENCE.md)). The real value is in key protection, reproducible builds, provenance attestations and dependency hygiene. R8 is still worth enabling for size and speed ([shrink-code](https://developer.android.com/build/shrink-code)).
- **"BLA (Blind LLM Agents)" exists** (MIT, by Timo Zhang, repo `qybaihe/bla`, npm `bla-agents`) ([GitHub](https://github.com/qybaihe/bla), [The Register, 2026-11-10](https://www.theregister.com/ai-and-ml/2026/11/10/to-thwart-reverse-engineering-by-agents-dev-proposes-blinding-them/5308897)). It is **not suitable for 123Map**:
  - Its Android DEX shield is "unit-tested but not verified" against its own test agent, and APK re-signing is unsupported.
  - Output varies with a random per-project seed, which conflicts with F-Droid byte-for-byte verification.
  - In the author's own study, the agent "still reconstructed the functionality in all hardened runs".
  - It cannot hide code that is already public on GitHub.
- **Tool verdicts.**
  - **Adopt:** TruffleHog (or GitHub secret scanning), Dependabot with Gradle dependency submission, OSV-Scanner, mobsfscan/MobSF, Android Lint (already in CI), Claude Code Security Review (trusted PRs only), CodeQL or Semgrep.
  - **Trial:** Trivy (Dockerfile only), ClamAV on release APKs, Codex Security, the Cloudflare security-audit skill, NVIDIA SkillSpector (for the developer machine, not the app).
  - **Skip:** Strix, Nuclei, PyRIT, BLA. Details in the tool table.
- **Supply-chain warning:** in March 2026, attackers force-pushed 76 of 77 `aquasecurity/trivy-action` tags with malicious code. The advisory says to pin actions to full commit SHAs ([GHSA-69fq-xp46-6x23](https://github.com/aquasecurity/trivy/security/advisories/GHSA-69fq-xp46-6x23), [Aqua](https://www.aquasec.com/blog/trivy-supply-chain-attack-what-you-need-to-know/)). 123Map's `ci.yml` uses tag refs (`@v4`) and has no `permissions:` block. GitHub recommends SHA pinning and a least-privilege `GITHUB_TOKEN` ([secure-use](https://docs.github.com/en/actions/reference/security/secure-use)).

---

## 1. F-Droid inclusion

### 1.1 Policy requirements and how 123Map fits

| Requirement | Source | 123Map status |
|---|---|---|
| All apps must be FLOSS (licences approved by DFSG, FSF, GNU or OSI) | [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) | GPL-3.0-or-later: OK |
| Built from public source; "proprietary build tools are strictly forbidden" | same | Gradle, AGP and Docker are all FLOSS: OK |
| Prebuilt dependencies only from trusted Maven repos (Maven Central, Google Maven, JitPack.io, …), and "binaries must still be freely licensed" | same | `google()`, `mavenCentral()`, JitPack limited to `com.github.mik3y` (MIT, per `settings.gradle.kts` comment): OK |
| No proprietary tracking or ads libraries (Play Services, Firebase, Crashlytics, …) | same | None present (no GMS): OK |
| No downloading of executable binaries (add-ons, auto-updates) "without explicit opt-in consent"; declining must not be harder than accepting; the prompt must explain that F-Droid's checks are bypassed | same | **Conflict:** the update check offers the GitHub APK. Remove it from the F-Droid flavour. |
| Undisclosed anti-features lead to rejection | same | Disclose or remove (see 1.2) |

### 1.2 Anti-features

Definitions are from [Anti-Features](https://f-droid.org/docs/Anti-Features/). The valid list for metadata is in [Build Metadata Reference](https://f-droid.org/docs/Build_Metadata_Reference/).

- **Tracking:** apps that "track you and/or report your activity to somewhere, either without your permission or by default". The page names "checking for updates without your knowledge or permission" as an example, and says it is not flagged if the check is opt-in and off by default. 123Map checks `api.github.com` once a day automatically (`UpdateCheck.kt`, `docs/RELEASING.md`), so it would trigger this as built today.
- **NonFreeNet:** apps that "promote or depend entirely on a proprietary network service". The default map is OpenStreetMap tiles, NTRIP casters are configured by the user, and GitHub is used only for the update check. I found nothing in the policy that would make 123Map *depend entirely* on a proprietary service. The reviewer decides (unverified how they would rule).
- **TetheredNet:** not applied when users can point the app at a self-hostable alternative. Tile sources and NTRIP are configurable, so it should not apply.
- **NonFreeDep, NonFreeAssets, Ads:** no evidence that any apply. The bundled licence texts come from repository files (`copyLicenses` task).

**Recommendation:**
1. Add product flavours `github` (keeps the update check), `fdroid` and `play` (both set `UPDATE_URL` to empty and hide the menu entry).
2. Point fdroiddata at `gradle: [fdroid]`. The Build Metadata Reference documents the `gradle:` key, and flavour names are case-sensitive.
3. F-Droid looks for fastlane metadata under `src/<buildFlavor>/fastlane/metadata/android/<locale>/` when a flavour is set, and also at the repository root ([Descriptions guide](https://f-droid.org/docs/All_About_Descriptions_Graphics_and_Screenshots/)).

### 1.3 fdroiddata metadata

The file is `metadata/app.map123.yml` in a fork of `fdroiddata` on GitLab. The branch is named after the app ID, and you open a merge request "New App: app.map123" ([Quick Start](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)).

Key fields ([Build Metadata Reference](https://f-droid.org/docs/Build_Metadata_Reference/)):

- **`License`:** `GPL-3.0-or-later` (one SPDX identifier).
- **`Categories`:** must be a list, even with one item.
- **`RepoType`:** `git`. **`Repo`:** public https URL.
- **`Builds`:** each build needs `versionName`, `versionCode` and `commit`. The reference says to use the full commit hash, not a branch or tag.
- **Updates:** `UpdateCheckMode: Tags` plus `AutoUpdateMode: Version` (no pattern with Tags). This fits the existing `v<versionName>` tags (`docs/RELEASING.md`).
- **`Binaries`** (supports `%v` and `%c`) plus **`AllowedAPKSigningKeys`** (lowercase hex SHA-256 of the signing certificate): these enable the reproducible, developer-signed path.

Before you open the MR, run `fdroid readmeta`, `fdroid rewritemeta`, `fdroid checkupdates --allow-dirty`, `fdroid lint` and `fdroid build` in the fdroidserver container, or let the fork's CI run them ([Quick Start](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)).

Illustrative sketch (field names verified against the reference; values are 123Map assumptions):

```yaml
Categories: [Navigation]          # pick from fdroiddata config/categories.yml
License: GPL-3.0-or-later
SourceCode: https://github.com/jokopal/123Map
IssueTracker: https://github.com/jokopal/123Map/issues
RepoType: git
Repo: https://github.com/jokopal/123Map.git
Binaries: https://github.com/jokopal/123Map/releases/download/v%v/123Map-%v.apk
AllowedAPKSigningKeys: <sha256-of-release-cert>
Builds:
  - versionName: 1.0.1
    versionCode: 10001
    commit: <full-sha>
    subdir: app
    gradle: [fdroid]
AutoUpdateMode: Version
UpdateCheckMode: Tags
```

Caveat: the `Binaries` URL must match the APK the fdroid flavour produces. If the GitHub release ships the `github` flavour, the binaries will differ, and verification will fail. Either publish the fdroid-flavour APK as well, or make the flavours byte-identical apart from a runtime flag. That second option is my inference and has not been tested.

### 1.4 Fastlane metadata structure

From [All About Descriptions, Graphics and Screenshots](https://f-droid.org/docs/All_About_Descriptions_Graphics_and_Screenshots/):

- **Location:** `fastlane/metadata/android/<locale>/` at the repository root, or `src/<flavor>/fastlane/...`. `en-US` is the fallback locale.
- **Text files:** `title.txt` (≤50 chars), `short_description.txt` (≤80, mandatory), `full_description.txt` (≤4000, mandatory).
- **Changelogs:** `changelogs/<versionCode>.txt` (≤500 chars). The file name must be the literal versionCode, e.g. `changelogs/10001.txt`.
- **Images:** `images/icon.png`, `images/featureGraphic.png`, `images/phoneScreenshots/1.png …`. PNG or JPEG only. F-Droid strips metadata and may recompress images.

### 1.5 Signing: F-Droid-signed vs developer-signed

From [Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/):

- **Default:** F-Droid builds and signs with its own key. Users can then not switch between the GitHub APK and the F-Droid APK without uninstalling, because the signatures differ.
- **Reproducible, developer-signed:** F-Droid copies your signature onto its own rebuild and checks that it verifies. "The APKs must be completely identical before and after signing (apart from the signature)." If they match, F-Droid publishes **your** APK, and "F-Droid will never attempt to publish APKs signed by F-Droid". If they do not match, "F-Droid will skip publishing this version".
- **Pitfalls listed** that apply to 123Map:
  - Embedded timestamps.
  - Mixed JDKs: use one JDK. The project uses JDK 17 (Temurin in Docker); F-Droid's build server uses Debian JDKs.
  - **apksigner from build-tools ≥ 35.0.0-rc1:** sign with build-tools 34 apksigner (my inference from the page's recommendation).
  - **Baseline profile files** (`baseline.prof`/`.profm`) can be non-deterministic.
  - Resource shrinking and PNG crunching can be non-deterministic.
  - CPU-count-dependent dex output.
  - Release APKs must be built from a clean checkout of the tag.
- **Google's Dependency Info Block:** F-Droid rejects APKs that carry it, and the fix is `android { dependenciesInfo { includeInApk = false; includeInBundle = false } }`. Sources are an F-Droid forum thread and F-Droid GitLab issues, not formal policy text ([forum](https://forum.f-droid.org/t/build-fails-with-found-extra-signing-block/29220), [fdroid/admin#367](https://gitlab.com/fdroid/admin/-/issues/367)). Google's tracker notes that the block changes on every signed build, which breaks reproducibility ([issuetracker 268071369](https://issuetracker.google.com/issues/268071369)). Set `includeInApk = false` for the F-Droid and GitHub flavours. Play needs the AAB setting; `includeInBundle` can stay true for Play.

### 1.6 Timeline

- **Review queue:** no stated duration. The guide only says to wait for packagers and respond promptly ([Quick Start](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)).
- **After merge:** "somewhere around 24 to 48 hours" until the app appears, if there are no build problems. The delay comes from a signing step that needs a human.
- Typical real-world queue times are **unverified**; I found no primary source.

### 1.7 Context: developer verification

- **Who is covered and when:** Google requires apps on certified devices to be registered by verified developers. Enforcement began 30 Sep 2026 in four countries including Indonesia, for installs from the participating stores listed above. It expands to all third-party stores and globally in 2027 ([guides](https://developer.android.com/developer-verification/guides.md.txt)).
- **Indonesia today:** F-Droid and direct GitHub APK installs are not on the September 2026 list. Google says verification applies "regardless of your app's download source" on certified devices, and calls the 2027 expansion global ([guides](https://developer.android.com/developer-verification/guides.md.txt)).
- **Options for the owner:**
  - Register `app.map123` with the release-key SHA-256, plus F-Droid's key if F-Droid signs, through the Android Developer Console or Play Console. If the repository re-signs, an `adi-registration.properties` snippet may be needed in `assets/` ([open-source registration](https://developer.android.com/developer-verification/guides/open-source-app-registration)).
  - Or rely on users enabling the advanced flow.
- **F-Droid's position:** it advises developers not to sign up ([F-Droid open letter](https://f-droid.org/2026/02/24/open-letter-opposing-developer-verification.html)). This is a policy choice for the owner.

---

## 2. Google Play release (new personal developer account)

### 2.1 Account and testing gate

- **Closed test:** personal accounts created after 13 Nov 2023 must run a closed test with "a minimum of 12 testers who have been opted in continuously for at least 14 days". Then apply via Dashboard, "Apply for production". The application has three sections, and "review usually takes seven days or less" ([Play Help 14151465](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en)).
- **Plan for** about 3 weeks or more from the first closed-test release to production access.

### 2.2 Target API and platform requirements

- **Target API:** from 31 Aug 2026, new apps and updates must target **API 36**. Existing apps must target 35 or higher to stay visible to new users on newer OS versions. An extension to 1 Nov 2026 was available ([target-sdk](https://developer.android.com/google/play/requirements/target-sdk)). 123Map targets 36: OK. The fetched page does not give the 2027 requirement (API 37 is **unverified**).
- **AAB:** required for new apps since Aug 2021 ([app-bundle](https://developer.android.com/guide/app-bundle)). Add `bundlePlayRelease` to the release script.
- **16 KB page size:**
  - "Starting February 1, 2027, if your app updates don't support 16 KB memory page sizes, you won't be able to release these updates" (apps targeting 35+, 64-bit devices).
  - AGP ≥ 8.5.1 packs uncompressed `.so` files 16 KB-aligned. 123Map uses AGP 8.11.1.
  - Verify with `zipalign -c -P 16 -v 4 app.apk` or `check_elf_alignment.sh`. For an AAB, `bundletool dump config` should show `PAGE_ALIGNMENT_16K` ([page-sizes](https://developer.android.com/guide/practices/page-sizes)).
  - The only native code expected is MapLibre's (android-v11.5.0 added "Compile for Android with support for 16 KB page sizes", [release](https://github.com/maplibre/maplibre-native/releases/tag/android-v11.5.0)). I did not check whether usb-serial-for-android ships native code; verify with APK Analyzer.

### 2.3 Play App Signing

- **Defaults:** new apps are enrolled automatically, with Google-generated keys (now "quantum-ready, hybrid signing"). You keep only the **upload key**. Google holds the app-signing key and can reset a lost upload key ([Play Help 9842756](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en)).
- **Using your own key:** for a new app, you can provide your own app-signing key only "before the app is released to open testing or production".
- **Implication for 123Map:** to keep one signature across GitHub, F-Droid (reproducible) and Play, so users can move between channels, upload the existing release key to Play App Signing **before** open testing or production. Use a **separate** upload key, as the page recommends.

### 2.4 Self-updating and REQUEST_INSTALL_PACKAGES

- **Self-update rule:** "An app distributed via Google Play may not modify, replace, or update itself using any method other than Google Play's update mechanism". Also, "an app may not download executable code (such as dex, JAR, .so files) from a source other than Google Play" ([Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379?hl=en)).
- **123Map's current behaviour:** it does not declare `REQUEST_INSTALL_PACKAGES`. It opens the release APK URL with `ACTION_VIEW` (`MainActivity.kt:230`). The policy text has no explicit statement on *linking* to an external APK (unverified either way).
- **REQUEST_INSTALL_PACKAGES policy:** self-updating outside Play is not a permitted use ([Play Help 12085295](https://support.google.com/googleplay/android-developer/answer/12085295?hl=en)).
- **Action:** the `play` flavour must compile the update check out (`UPDATE_URL = ""` and hide the menu entry). Do not add Play Core in-app updates either: it is proprietary and would break F-Droid parity. Play's own update mechanism is enough.

### 2.5 Permissions and declarations relevant to 123Map

| Item in manifest | Play requirement | Source |
|---|---|---|
| `ACCESS_FINE_LOCATION` | New **precise location declaration**: "All apps requesting precise location … must complete a declaration in the Play Console". The declaration form arrives Dec 2026; enforcement for apps targeting Android 17 is expected late Jan 2027; "policy compliance is mandatory for all apps" on 27 Jan 2027. The location button is required only for *one-time* precise use. A survey app needs persistent fine location for its core function, so justify it in the declaration. | [Play Help 17033915](https://support.google.com/googleplay/android-developer/answer/17033915?hl=en) |
| No `ACCESS_BACKGROUND_LOCATION` | The background-location form applies only if that permission is declared (target 29+). FGS location use "is subject to review"; it must continue a user-initiated action and stop when the action ends. If it amounts to background access, the background rules apply. | [Play Help 9799150](https://support.google.com/googleplay/android-developer/answer/9799150?hl=en) |
| FGS `location` (TrackRecordingService, MockLocationService), FGS `dataSync` (AreaDownloadService) | Targets 34+ must declare each FGS type under App content: description, user impact if deferred or interrupted, a video showing how the user triggers it, and a use case. | [Play Help 13392821](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en), [service-types](https://developer.android.com/develop/background-work/services/fgs/service-types) |
| `dataSync` behaviour on Android 15+ | When targeting 35+, `dataSync` FGS may run 6 h per 24 h in the background. Implement `Service.onTimeout(int,int)` and call `stopSelf()`, or the app crashes with `RemoteServiceException`. | [fgs/timeout](https://developer.android.com/develop/background-work/services/fgs/timeout) |
| `connectedDevice` FGS (not used today) | Fits a service that keeps a Bluetooth or USB GNSS receiver session alive in the background. Prerequisite: `BLUETOOTH_CONNECT` granted or `UsbManager.requestPermission()`. Needs its own declaration if added. | [service-types](https://developer.android.com/develop/background-work/services/fgs/service-types) |
| `ACCESS_MOCK_LOCATION` | I found **no Play policy page** that addresses mock-location provider apps; see Open questions. | — |
| `CAMERA`, `BLUETOOTH_CONNECT` | Standard runtime permissions; no special Play declaration found. | — |
| `WAKE_LOCK` | Android vitals flags partial wake locks totalling ≥2 h per 24 h (in the background or while an FGS runs). Wake locks from location APIs are exempt. More than 5% of sessions over 28 days "can affect your app's visibility". | [vitals/wakelock](https://developer.android.com/topic/performance/vitals/wakelock) |
| Data safety | Required for every published app, including apps that collect nothing. "Collect" means "transmitting data from your app off a user's device". A privacy policy is required. | [Play Help 10787469](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en) |

**Data safety notes for 123Map:**
- What leaves the device:
  - Tile requests: IP address and User-Agent, sent to the tile host.
  - NTRIP: credentials and a GGA rover position, sent to a **user-configured** caster (`NmeaWriter.gga`, "VRS needs the rover position").
  - The update check: IP address and version, sent to GitHub. This is removed in the Play flavour.
- Whether sending location to a user-chosen third-party caster counts as "collection" for this form is **not settled** by the fetched page. Disclose conservatively: precise location, app functionality, not retained by the developer. The roadmap's "privacy statement" item should cover all three flows.

---

## 3. Android security hardening

### 3.1 Cleartext and NTRIP

- **Defaults:** cleartext is disabled by default when targeting 28+. Opt-ins go per domain with `<domain-config cleartextTrafficPermitted="true">` ([security-config](https://developer.android.com/privacy-and-security/security-config)).
- **Limits of that setting:** the policy is honoured "on a best effort basis … there's no expectation that the `Socket` API will honor this flag" ([NetworkSecurityPolicy](https://developer.android.com/reference/android/security/NetworkSecurityPolicy)). 123Map's NTRIP client uses a raw `Socket`, so it is unaffected. Its HTTP stacks (OkHttp for tiles, `HttpURLConnection` for updates) are affected.
- **Risk:** NTRIP 1/2 send credentials as `Authorization: Basic` (base64 only) and the GGA position in plaintext. Google lists cleartext communication as a MASVS-NETWORK risk ([risks index](https://developer.android.com/privacy-and-security/risks)).
- **Recommendations:**
  1. Add an optional "Use TLS" toggle. Wrap the socket with `SSLSocketFactory` and verify the hostname. Whether a given caster offers TLS, and on which port, varies; common ports are **unverified**.
  2. Show a plaintext warning when TLS is off.
  3. Add an explicit `network_security_config.xml` with `base-config cleartextTrafficPermitted="false"`, so a user-entered `http://` WMS or tile URL fails visibly instead of silently. Alternatively, allow cleartext deliberately, with a warning in the UI.
  4. Consider certificate transparency: available on API 36, default-on at 37 ([security-config](https://developer.android.com/privacy-and-security/security-config)).

### 3.2 Credentials (Keystore)

- **Guidance:** Android Keystore key material "remain[s] non-exportable", can be bound to the TEE or StrongBox, and "never enters the application process". StrongBox is "not necessary" for most apps ([keystore](https://developer.android.com/privacy-and-security/keystore)).
- **123Map today:** `SecretBox.kt` generates an AES key in `AndroidKeyStore`, and `gnss.xml` is excluded from cloud backup and device-to-device transfer, for both Android 12+ and 11-and-lower. Google's guidance is to exclude sensitive data and to configure both rule files ([backup best practices](https://developer.android.com/privacy-and-security/risks/backup-best-practices)). This is correct as built.
- **Remaining decision:** the roadmap's open item "decide `allowBackup` for project data". Auto Backup is encrypted in transit and at rest, and end-to-end with a lock screen on Android 9+ (same source). Projects can be large; check the Auto Backup quota before including them (quota not researched here).

### 3.3 Exported components, intents, FileProvider

- **Exported components:** only `MainActivity` is exported, with VIEW/SEND intent filters for geodata MIME types and a USB-attach filter. Services and the FileProvider are `exported="false"`. That matches Google's guidance under android:exported, permission-based access control and intent redirection ([risks index](https://developer.android.com/privacy-and-security/risks)).
- **FileProvider:** `file_paths.xml` exposes only `files/projects/` and `cache/export/`. That is narrow, compared with the risk Google describes in "Improperly Exposed Directories to FileProvider" (same index).
- **Import attack surface** (KML, KMZ, GPX, CSV, ZIP, GeoPackage, SW Maps). The relevant Google risk pages are Zip Path Traversal, XML External Entities Injection, SQL injection, and "Improperly trusting ContentProvider-provided filename" ([risks index](https://developer.android.com/privacy-and-security/risks)).
  - `ProjectRestore.kt` and `ExportTable.kt` already check `canonicalPath` against the target directory.
  - `ZipArchive.kt` pre-checks the central directory.
  - Audit item: confirm every ZIP extractor, including `MediaImport.kt` and `SwMapsReader.kt`, uses the same canonical-path guard.
  - Audit item: confirm that `XmlPullParser` DOCDECL processing stays off.

### 3.4 R8 and obfuscation: what it can and cannot do here

- **What R8 does:** shrinking, inlining, class merging and renaming, for "faster startup time, reduced memory usage … fewer ANRs". Google says to "always enable optimization for your app's release build". On AGP 8.x, set `isMinifyEnabled = true` and `isShrinkResources = true` ([shrink-code](https://developer.android.com/build/shrink-code)). 123Map has it off pending a device test (`app/build.gradle.kts`).
- **What obfuscation does not do for a GPL app with public source:** anyone, human or model, can read the code on GitHub. Renaming in the APK protects nothing that the repository does not already disclose.
- **What MASVS says:** resilience measures are "defense-in-depth". "The absence of these measures does not in itself constitute a vulnerability", and they "must not be used as a substitute for proper security architecture". For public-interest contexts, MASVS recommends open source, and security that relies "on verifiable design, strong cryptography, and server-side validation" ([MASVS-RESILIENCE](https://raw.githubusercontent.com/OWASP/masvs/master/Document/11-MASVS-RESILIENCE.md)).
- **Where the value actually is:**
  1. **No secrets in the APK.** 123Map ships none today. Keep it that way, and never embed API keys for tile providers.
  2. **Signing key protection** (3.6).
  3. **Integrity of distributed binaries:** F-Droid reproducible verification (1.5), GitHub artifact attestations (`actions/attest`, verified with `gh attestation verify`) ([artifact attestations](https://docs.github.com/en/actions/how-tos/secure-your-work/use-artifact-attestations/use-artifact-attestations)), and published SHA-256 checksums.
- **Caution when combining tools:** "Tools that replace or modify R8's output can negatively impact runtime performance" ([shrink-code](https://developer.android.com/build/shrink-code)). Post-R8 DEX transformers such as BLA are discouraged by Google on performance grounds too.

### 3.5 Play Integrity is not an option off Play

- **What it checks:** the API verifies the "genuine app, installed by Google Play". Its verdicts include `appLicensingVerdict == LICENSED` (installed from Play) and `PLAY_RECOGNIZED` ([Play Integrity overview](https://developer.android.com/google/play/integrity/overview)).
- **Why it does not fit:** it needs Google Play on the device and a backend to check verdicts. 123Map has no GMS and no backend, and F-Droid or GitHub installs would fail `LICENSED` by design. Do not use it.

### 3.6 Signing key and CI hygiene

- **Release key storage:** the key and passwords are git-ignored (`keystore/`, `keystore.properties`, `*.jks`) and documented in `docs/RELEASING.md`. Add a secret scanner (section 5) so an accidental commit is caught.
- **Losing the key:**
  - With Play App Signing, a lost **upload** key can be reset, but a self-managed app-signing key cannot ([Play Help 9842756](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en)).
  - For GitHub and F-Droid there is no reset. Keep the offline backups the RELEASING doc already asks for.
- **CI:**
  - Pin all actions to full commit SHAs.
  - Add `permissions: contents: read` at the top of the workflow.
  - Avoid `pull_request_target` ([secure-use](https://docs.github.com/en/actions/reference/security/secure-use)).
  - The Trivy incident shows that tag refs are a real risk ([GHSA-69fq-xp46-6x23](https://github.com/aquasecurity/trivy/security/advisories/GHSA-69fq-xp46-6x23)).
- **Dependency scanning:** see section 5.
  - Gradle-native scanners (OSV-Scanner, Trivy, Semgrep Supply Chain) need a `gradle.lockfile`. OSV-Scanner also reads `gradle/verification-metadata.xml` ([OSV-Scanner lockfiles](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/), [Trivy Java](https://trivy.dev/latest/docs/coverage/language/java/), [Semgrep SCA](https://docs.semgrep.dev/semgrep-supply-chain/sca-package-manager-support)).
  - Enabling Gradle dependency locking (`dependencyLocking { lockAllConfigurations() }`) and dependency verification ([Gradle docs](https://docs.gradle.org/current/userguide/dependency_verification.html); page not fetched in this session) unlocks all of them.

---

## 4. Performance and power saving

### 4.1 Location updates

- **The three cost drivers:** accuracy, frequency and latency. "Pass the largest possible value" for the interval, "reserve intervals of a few seconds for foreground use cases", and use a max update delay several times the interval to batch updates ([location/battery](https://developer.android.com/develop/sensors-and-location/location/battery)). The page is written for the Fused Location Provider (GMS). Without GMS, the same knobs exist on the platform/androidx side: `LocationRequestCompat` interval, min distance, quality and max update delay ([LocationRequestCompat.Builder](https://developer.android.com/reference/androidx/core/location/LocationRequestCompat.Builder); reference page not fetched).
- **123Map today:** `InternalGnssSource` requests `GPS_PROVIDER` at 1000 ms, 0 m. That is fine for live survey and stakeout.
- **For long track recording:**
  - Make the interval and minimum distance user-selectable.
  - Use a max update delay when the screen is off.
  - Stop the phone GNSS completely while an external Bluetooth, USB or TCP receiver is the active source.
- **Background throttling:** background location is limited to "a few times an hour" (Android 8+). Recording therefore has to stay in the `location` FGS started from the UI ([location/battery](https://developer.android.com/develop/sensors-and-location/location/battery), [fgs/launch](https://developer.android.com/develop/background-work/services/fgs/launch)).

### 4.2 Foreground services, Doze and battery-optimisation exemptions

- **Starting an FGS:** from target 31, an FGS cannot start from the background (with exceptions). From target 34, the type permission is checked at `startForeground()` ([fgs/launch](https://developer.android.com/develop/background-work/services/fgs/launch)).
- **Doze:** it "suspends network access" and "ignores wake locks". App Standby does not apply while an app runs an FGS. Google warns: "Don't start a foreground service just to prevent the system from determining that your app is idle" ([doze-standby](https://developer.android.com/training/monitoring-device-state/doze-standby)).
- **Exemptions:** `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is limited to acceptable use cases. "Google Play policies prohibit apps from requesting direct exemption … unless the core function of the app is adversely affected". A peripheral companion that only syncs periodically is listed as **not acceptable** (same page).
  - A GNSS survey app recording through a `location` FGS generally does not need the exemption.
  - For NTRIP corrections during long screen-off logging, test first with `adb shell dumpsys deviceidle force-idle`.
  - If an exemption proves necessary, link users to `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`. The direct request needs justification on Play.
- **`dataSync` for area downloads:** subject to the 6 h per 24 h cap and `onTimeout` handling. Google suggests alternative APIs (data transfer options) instead of `dataSync` ([fgs/timeout](https://developer.android.com/develop/background-work/services/fgs/timeout)).

### 4.3 Sensors (AR, heading, camera stamp)

- **Delay values:** `SENSOR_DELAY_GAME` is 20,000 µs, `SENSOR_DELAY_UI` is 60,000 µs, `SENSOR_DELAY_NORMAL` is 200,000 µs. "Specify the largest delay that you can … Using a larger delay imposes a lower load on the processor and therefore uses less power."
- **Unregister when paused:** "The system will not disable sensors automatically when the screen turns off."
- **Rate limit:** motion sensors are capped at 200 Hz without `HIGH_SAMPLING_RATE_SENSORS` (target 31+).
- **Background:** apps on Android 9+ get no continuous sensor events in the background.
- **Keep `onSensorChanged` light** ([sensors_overview](https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview)).
- **123Map:** AR uses `SENSOR_DELAY_GAME`, which is appropriate for an overlay that tracks head motion. Heading and FieldCamera use `SENSOR_DELAY_UI`. All use `callbackFlow` + `awaitClose` → `unregisterListener`; make sure collection is lifecycle-scoped (`repeatOnLifecycle` or `collectAsStateWithLifecycle`). Batching via `maxReportLatencyUs` (`SensorManager.registerListener` overload, [SensorManager](https://developer.android.com/reference/android/hardware/SensorManager); page not fetched) adds latency and is not useful for live AR.

### 4.4 CameraX

- **Lifecycle binding:** binding use cases to a lifecycle means the camera is "safely disposed of, not consuming any resources" when inactive. Bind all use cases in a single `bindToLifecycle` call.
- **Stream sharing cost:** on FULL-level or lower hardware, Preview + VideoCapture + ImageCapture/ImageAnalysis may force stream sharing, which costs "slightly higher latency and reduced battery life" ([camerax/architecture](https://developer.android.com/media/camera/camerax/architecture)).
- **For 123Map:** bind only Preview + ImageCapture for the field camera. Add ImageAnalysis only if it is actually needed (for example a future AR video).

### 4.5 Baseline Profiles and Macrobenchmark

- **Gains:** "about 30%" faster code paths from first launch. Generate the profile with Macrobenchmark's `BaselineProfileRule` from an unobfuscated variant; R8 rewrites the rules for the release build. The page lists AGP ≥ 8.0, `benchmark-macro-junit4` ≥ 1.5.0 and `profileinstaller` ≥ 1.4.1 as minimum recommended versions ([baselineprofiles/overview](https://developer.android.com/topic/performance/baselineprofiles/overview)).
- **Caveat for 123Map's channels:** "Non-Google-Play-Store app distribution channels might not support using Baseline Profiles at installation"; the benefit arrives after background dexopt (same page). F-Droid also flags `baseline.prof` as a reproducibility risk ([Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/)).
- **Recommendation:** adopt only after R8 is on and the reproducible pipeline is proven. Then check that `baseline.prof` is deterministic across two clean builds.

### 4.6 Compose

- **Configuration first:** build in release mode with R8, and use Baseline Profiles. Compose ships a default profile, and an app-specific one is better.
- **Best practices:** `remember` expensive work; stable `key`/`contentType` in lazy lists; `derivedStateOf` (or `computedStateOf` on Compose 1.13+); defer state reads with lambda modifiers such as `Modifier.offset { }`; avoid backwards writes ([compose/performance](https://developer.android.com/develop/ui/compose/performance)).
- **Most relevant here:** the GNSS status, coordinates and AR overlay update often. Read those in draw or layout lambdas, not in composition.

### 4.7 MapLibre

- **Cache APIs:** `OfflineManager` exposes `setMaximumAmbientCacheSize`, `clearAmbientCache`, `packDatabase`/`runPackDatabaseAutomatically`, and `setOfflineMapboxTileCountLimit` (default 6,000) ([OfflineManager API](https://maplibre.org/maplibre-native/android/api/-map-libre%20-native%20-android/org.maplibre.android.offline/-offline-manager/index.html)). 123Map uses its own `TileDownloader` (MAX_TILES 30,000). Cap the ambient cache explicitly so storage use stays predictable.
- **Vulkan:** a Vulkan build is published as `org.maplibre.gl:android-sdk-vulkan` ([Maven Central](https://central.sonatype.com/artifact/org.maplibre.gl/android-sdk-vulkan)). I found no primary benchmark of Vulkan vs OpenGL ES on Android (unverified).
- **Performance guide:** I found **no consolidated MapLibre Android performance guide** (unverified gap). General practice is to keep large GeoJSON updates off the UI thread; the MapLibre Flutter plugin docs note the JSON encode cost ([flutter-maplibre-gl performance](https://maplibre.org/flutter-maplibre-gl/advanced/performance/), not Android-native).
- **OSM tile policy (compliance, not speed):**
  - "Offline use is not permitted on tile.openstreetmap.org." Region "download for offline use" buttons are prohibited. Apps must send a unique User-Agent and honour cache headers, caching at least 7 days if they cannot read them ([OSMF tile policy](https://operations.osmfoundation.org/policies/tiles/)).
  - 123Map sends `123Map/<version> (Android)` (`MapLibreSetup.kt`) and has an `isOsmTileServer` check in `TileDownloader.kt`. Verify that this check blocks area downloads for OSM.

---

## 5. Security tools: evaluation for 123Map

Context: a Kotlin Android app, Gradle, Docker build image, GitHub Actions, no backend (possibly a tiny static site later), public GPL repository, no LLM features.

### 5.1 Tools the owner listed

1. **Strix** ([github.com/usestrix/strix](https://github.com/usestrix/strix)).
   - **What it is:** Apache-2.0 "autonomous AI penetration testing agents" from `usestrix` (strix.ai).
   - **Targets:** deployed web apps, APIs (OpenAPI/Postman) and code repositories. Classes covered: access control, injection, SSRF/XXE, XSS, auth/session, API flaws.
   - **Needs:** Docker and an LLM API key.
   - **CI:** `strix -n -t ./ --scan-mode quick` on `pull_request`.
   - **Fit:** no mobile or Android mention. 123Map has no web or API surface.
   - **Verdict: skip.** Revisit if a backend appears.
2. **"Cloudflare Security Audit"** = **`cloudflare/security-audit-skill`** ([GitHub](https://github.com/cloudflare/security-audit-skill)).
   - **What it is:** an MIT coding-agent skill from Cloudflare. It runs a multi-phase audit: reconnaissance → coverage-led hunting → validation → structured output → independent verification → report.
   - **Coverage:** includes a "desktop, mobile, and local IPC" class ("exported-component, deep-link, webview…").
   - **Output:** `findings.json`, `REPORT.md`, etc. No SARIF and no documented CI usage. It needs an agent with sub-agents and a sandbox without network access.
   - **Install:** `npx skills add https://github.com/cloudflare/security-audit-skill --skill security-audit`.
   - **Fit:** it is not Cloudflare's hosted scanner. The name also matches a SOC 2 compliance page ([Cloudflare SOC 2](https://www.cloudflare.com/trust-hub/compliance-resources/soc-2/)), which is irrelevant here. 123Map has no Cloudflare-hosted backend, so any Cloudflare dashboard or zone scanner would not apply (no specific product page checked).
   - **Verdict: trial**, as a periodic manual deep audit run with Claude Code.
3. **Trivy** (Aqua Security, Apache-2.0) ([GitHub](https://github.com/aquasecurity/trivy)).
   - **Scans:** vulnerabilities/SBOM, IaC misconfigurations, secrets and licences, in images, filesystems, git repos and Kubernetes.
   - **Gradle:** needs a `*gradle.lockfile` ([Trivy Java](https://trivy.dev/latest/docs/coverage/language/java/)).
   - **Fit:** useful for `docker/android.Dockerfile` misconfigurations and the base image (`eclipse-temurin:17-jdk-jammy`).
   - **Caution:** the March 2026 compromise of `trivy-action`/`setup-trivy` tags and v0.69.4–0.69.6 artefacts ([GHSA](https://github.com/aquasecurity/trivy/security/advisories/GHSA-69fq-xp46-6x23)). Pin by SHA and verify the cosign signature.
   - **CI:** `trivy config docker/` and `trivy image <built-image>`.
   - **Verdict: trial** (Dockerfile and image only). Use OSV-Scanner for app dependencies.
4. **Nuclei** (ProjectDiscovery, MIT) ([GitHub](https://github.com/projectdiscovery/nuclei)).
   - **What it is:** a template-based scanner for HTTP, DNS, TCP, SSL, file and code targets. No mobile mention.
   - **Fit:** nothing to scan without a backend. A static GitHub Pages site gains little.
   - **Verdict: skip.**
5. **TruffleHog** (Truffle Security, **AGPL-3.0**) ([GitHub](https://github.com/trufflesecurity/trufflehog)).
   - **What it is:** a secrets scanner for git history, filesystems, GitHub and Docker. It **verifies** found credentials against their APIs.
   - **CI:** `trufflesecurity/trufflehog` action with `extra_args: --results=verified,unknown` and `fetch-depth: 0`. Pin the SHA instead of `@main`.
   - **Fit:** directly relevant (keystore passwords, future API keys). AGPL applies only if you modify and offer it as a service; running it in CI is fine (my reading).
   - **Verdict: adopt.** GitHub secret scanning is also on and free for public repos ([GitHub docs](https://docs.github.com/en/code-security/secret-scanning/introduction/about-secret-scanning)).
6. **NVIDIA SkillSpector** (NVIDIA, Apache-2.0) ([GitHub](https://github.com/NVIDIA/SkillSpector); [Help Net Security](https://www.helpnetsecurity.com/2026/08/03/skillspector-open-source-agent-skill-security-scanner/)).
   - **Verified:** it exists.
   - **What it scans:** AI-agent skills and MCP servers (Claude Code, Codex, MCP). Static checks (regex, Python AST, taint, YARA, OSV.dev) plus an optional LLM pass. `skillspector scan ./my-skill/ --no-llm`.
   - **Fit:** no Kotlin, APK or Android analysis. The 123Map repo contains no skills.
   - **Where it does help:** scanning agent skills and MCP servers installed on the developer machine that holds the release keystore. Compromised agent tooling is a key-exfiltration path (my inference).
   - **Verdict: trial, for the workstation only. Skip for the app.**
7. **Semgrep** ([docs](https://docs.semgrep.dev/supported-languages), [pricing](https://semgrep.dev/pricing), [GitHub](https://github.com/semgrep/semgrep)).
   - **Licence and editions:** the CE engine is LGPL-2.1. CE "can only analyze code within the boundaries of a single function or file".
   - **Kotlin:** **generally available** in Semgrep Code, with cross-file dataflow and 60+ Pro rules. Supply Chain covers Kotlin, but Gradle needs a `gradle.lockfile` (build-script resolution is beta and not on Windows) ([SCA support](https://docs.semgrep.dev/semgrep-supply-chain/sca-package-manager-support)).
   - **Free tier:** up to 10 contributors, 10 private repos, unlimited public repos.
   - **CI:** `semgrep ci`.
   - **Verdict: trial**, or use CodeQL instead (5.2). Running both is redundant for a one-person project.
8. **OpenAI Codex Security** ([announcement](https://openai.com/index/codex-security-now-in-research-preview), [dev guide](https://developers.openai.com/blog/building-security-review-into-your-sdlc-with-codex-security)).
   - **Status:** current name confirmed. Formerly "Aardvark"; research preview since **6 Mar 2026** for ChatGPT Pro, Enterprise, Business and Edu. Free for the first month of the preview; later pricing not stated.
   - **Usage:** runs as Codex Cloud PR security review, `npx @openai/codex-security scan .`, or the `openai/codex-security` GitHub Action with `OPENAI_API_KEY`. Uses an optional threat model at `docs/security/threat-model.md`.
   - **OSS access:** "Codex for OSS" offers maintainers free access, rolling out to cohorts.
   - **Languages:** not stated.
   - **Verdict: trial** if the owner gets OSS access. It overlaps with Claude Code Security Review.
9. **ClamAV** (Cisco; GPL-2.0) ([docs](https://docs.clamav.net/), [Docker](https://docs.clamav.net/manual/Installing/Docker.html)).
   - **What it is:** a signature-based malware scanner that extracts ZIP archives (an APK is a ZIP). Image `clamav/clamav`. `freshclam` runs at container start if no database exists.
   - **Usage:** `docker run --rm --mount type=bind,source=$PWD/release,target=/scandir clamav/clamav clamscan -r /scandir`.
   - **Fit:** low detection value for an artefact you built yourself, but a cheap tripwire against a compromised build environment. The docs do not mention APK specifically.
   - **Verdict: trial** (one release-workflow step).
10. **Claude Code Security Review** ([GitHub](https://github.com/anthropics/claude-code-security-review)).
    - **What it is:** an MIT GitHub Action from Anthropic, plus the `/security-review` command in Claude Code. It reviews PR diffs with Claude, is language-agnostic, filters low-impact noise, and posts line comments.
    - **Inputs:** `claude-api-key`, `exclude-directories`, `claude-model`, custom instruction files.
    - **Warning, verbatim:** "This action is not hardened against prompt injection attacks and should only be used to review trusted PRs". Enable "Require approval for all external contributors" on the public repo.
    - **Model:** the default `claude-model` is an older Opus; set a current one.
    - **Verdict: adopt** (owner PRs, plus `/security-review` before releases).
11. **BLA (Blind LLM Agents)** ([qybaihe/bla](https://github.com/qybaihe/bla), npm `bla-agents`, [The Register](https://www.theregister.com/ai-and-ml/2026/11/10/to-thwart-reverse-engineering-by-agents-dev-proposes-blinding-them/5308897)). A primary source exists, so the tool is real. Details:
    - **Maker and licence:** MIT, by Timo Zhang (developer and student).
    - **Techniques:** "Poison" (canaries, decoy manifests, shadow state machines), "Exhaust" (inflating analyser budgets), "Entangle" (SHA-256 binding between artefacts), runtime checks, and opt-in `--llm-directives` prompt-injection decoys.
    - **Targets:** JS/TS, Electron, WASM, Python, native, SQLite, model files, Android DEX.
    - **Android support:** "APK resigning unsupported; standalone DEX shield is in-tree", unit-tested but not verified against its test agent (REA).
    - **Effectiveness, per its own README:** in the real agent study, input tokens rose 1.86× to 3.58×, and the agent "still reconstructed the functionality in all hardened runs". Most budgets are defaults an attacker can raise. It "does not provide white-box cryptographic secrecy", and secrets should stay server-side.
    - **Coverage of the claims:** The Register says it "cannot prevent committed reverse engineering efforts". A SentinelLABS analysis is reported by search snippets to have found that it "slowed but did not stop analysis". I could not read that page (HTTP 429), so treat that claim as unverified ([SentinelLABS](https://www.sentinelone.com/labs/blinding-llm-agents-open-source-tool-aims-to-defeat-ai-assisted-reverse-engineering/)).
    - **Why it fails the owner's goal for 123Map:**
      - (a) The full source is public on GitHub. Any model can read it directly, so hardening the APK cannot hide anything the repo discloses.
      - (b) GPLv3 obliges you to give recipients the Corresponding Source, the "preferred form … for making modifications" ([GPL-3.0](https://www.gnu.org/licenses/gpl-3.0.html)). Hiding the logic conflicts with the licence's purpose. Shipping hardened binaries alongside the source is allowed, but it is pointless.
      - (c) Its per-project random seed breaks F-Droid byte-identical verification (1.5).
      - (d) It works on DEX after R8, which Google warns can hurt performance ([shrink-code](https://developer.android.com/build/shrink-code)).
      - (e) MASVS discourages resilience measures where transparency matters ([MASVS-RESILIENCE](https://raw.githubusercontent.com/OWASP/masvs/master/Document/11-MASVS-RESILIENCE.md)).
      - (f) In-binary prompt-injection strings and decoys risk antivirus or Play Protect heuristics (my inference; the VirusTotal claim is only in the unread SentinelLABS snippet).
    - **Verdict: skip.**
    - **Realistic alternatives for the owner's real concern** (others copying or tampering):
      - (1) The licence itself: GPL forces derivative apps to be open too. Add trademark/brand rules for the "123Map" name and icon (my suggestion; not researched).
      - (2) Integrity of what users install: one signing key across channels, F-Droid reproducible builds, GitHub artifact attestations, SHA-256 checksums, and developer-verification package registration (1.7).
      - (3) No secrets in the client.
      - (4) Keeping models from reading the source would require a private repository. That is incompatible with F-Droid, which needs a public source repo ([Quick Start](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)), and with the project's stated openness.
12. **Microsoft PyRIT** ([microsoft/PyRIT](https://github.com/microsoft/PyRIT); the old `Azure/PyRIT` repo is archived).
    - **What it is:** an MIT "open-source AI red teaming toolkit" for "generative AI systems". Targets are LLM providers or LLM-backed endpoints.
    - **Fit:** 123Map has no LLM features.
    - **Verdict: skip.**

### 5.2 Android-specific tools that fit better

- **Android Lint:** already runs in CI (`./gradlew lint`). It also flags non-16 KB-aligned native libraries ([page-sizes](https://developer.android.com/guide/practices/page-sizes)). Fail the build on new security-category issues.
- **MobSF** (GPL-3.0): static analysis of APK, AAB and zipped source, plus dynamic analysis; REST API. Run with `docker run -it --rm -p 8000:8000 opensecurity/mobile-security-framework-mobsf:latest` ([GitHub](https://github.com/MobSF/Mobile-Security-Framework-MobSF)). **mobsfscan** (LGPL-3.0) is the CI tool for Java and Kotlin source, with SARIF output: `mobsfscan . --sarif --output results.sarif`, or the `MobSF/mobsfscan` action ([GitHub](https://github.com/MobSF/mobsfscan)). **Adopt** mobsfscan in CI, and a manual MobSF scan of each release APK.
- **OWASP MASVS/MASTG:** use as the checklist. Google's Android risk pages are already mapped to MASVS categories ([risks index](https://developer.android.com/privacy-and-security/risks), [MASVS](https://mas.owasp.org/MASVS/)).
- **CodeQL:** supports Kotlin 1.8.0–2.4.2.x, which covers the project's 2.2.0 ([CodeQL languages](https://codeql.github.com/docs/codeql-overview/supported-languages-and-frameworks/)). Free for public repos (not re-verified this session). **Adopt** as the SAST choice over Semgrep CE.
- **Dependabot:**
  - Gradle version and security updates read `build.gradle.kts`, `gradle/libs.versions.toml` and `gradle.lockfile`.
  - Gradle alerts need the dependency graph uploaded through the submission API ([Dependabot ecosystems](https://docs.github.com/en/code-security/dependabot/ecosystems-supported-by-dependabot/supported-ecosystems-and-repositories)). Use `gradle/actions/dependency-submission` with `contents: write` on pushes to main ([gradle/actions](https://github.com/gradle/actions/blob/main/docs/dependency-submission.md)).
  - **Adopt.**
- **OSV-Scanner** (Google): reads `gradle.lockfile`, `buildscript-gradle.lockfile` and `gradle/verification-metadata.xml` ([lockfiles](https://google.github.io/osv-scanner/supported-languages-and-lockfiles/)). Licence not stated on the fetched pages. **Adopt** once lockfiles exist.
- **OWASP Dependency-Check** (Apache-2.0): Gradle plugin `dependency-check-gradle`; an NVD API key is "highly" recommended ([GitHub](https://github.com/dependency-check/DependencyCheck)). Overlaps with OSV-Scanner and Dependabot. **Optional.**
- **gitleaks** (MIT): `gitleaks git` / `gitleaks dir`, plus a pre-commit hook. The README says it is feature-complete and will get security patches only, as the maintainer moves to "Betterleaks" ([GitHub](https://github.com/gitleaks/gitleaks)). Use it as a **local pre-commit** hook beside TruffleHog in CI.

---

## Tool comparison table

| Tool | Maker | License / cost | Category | Applies to 123Map? | How to integrate | Verdict |
|---|---|---|---|---|---|---|
| Strix | usestrix (strix.ai) | Apache-2.0; LLM API cost | AI pentest (web/API/code) | No (no web/API surface; no Android mention) | `strix -n -t ./ --scan-mode quick` | Skip |
| Cloudflare security-audit-skill | Cloudflare | MIT; LLM cost | AI code audit skill (incl. mobile/IPC class) | Partly (manual deep audit) | `npx skills add https://github.com/cloudflare/security-audit-skill --skill security-audit` | Trial |
| Trivy | Aqua Security | Apache-2.0, free | SCA, IaC/Dockerfile, secrets, licences, container | Partly (Dockerfile/image; Gradle needs lockfile) | `trivy config docker/`; action pinned by SHA | Trial |
| Nuclei | ProjectDiscovery | MIT, free | DAST/network templates | No | n/a | Skip |
| TruffleHog | Truffle Security | AGPL-3.0, free OSS | Secrets (verified) | Yes | `trufflesecurity/trufflehog` action, `--results=verified,unknown`, SHA-pinned | Adopt |
| NVIDIA SkillSpector | NVIDIA | Apache-2.0 | Agent-skill/MCP scanner | No for app; yes for dev workstation skills | `skillspector scan <skill-dir> --no-llm` | Trial (workstation) |
| Semgrep | Semgrep Inc. | CE LGPL-2.1; platform free ≤10 contributors; Teams $30/contributor/mo | SAST (+SCA, secrets) | Yes (Kotlin GA in Pro; CE single-file) | `semgrep ci` | Trial (or CodeQL) |
| OpenAI Codex Security | OpenAI | Research preview (ChatGPT plans; Codex for OSS) | AI SAST / PR review | Yes | `npx @openai/codex-security scan .` / `openai/codex-security` action | Trial |
| ClamAV | Cisco | GPL-2.0, free | Malware signatures | Marginal (release APK tripwire) | `clamav/clamav` container `clamscan -r release/` | Trial |
| Claude Code Security Review | Anthropic | MIT; API cost | AI PR security review | Yes (trusted PRs only) | `anthropics/claude-code-security-review` action; `/security-review` | Adopt |
| BLA (Blind LLM Agents) | Timo Zhang (qybaihe) | MIT | Anti-AI-reverse-engineering binary hardening | No (public GPL source; DEX shield unverified; breaks reproducible builds) | n/a | Skip |
| Microsoft PyRIT | Microsoft | MIT | LLM red teaming | No (no LLM features) | n/a | Skip |
| Android Lint | Google | Apache-2.0 (AOSP), free | Static checks incl. security | Yes (already in CI) | `./gradlew lint` | Adopt (keep) |
| MobSF / mobsfscan | MobSF project | GPL-3.0 / LGPL-3.0, free | Mobile SAST (+DAST in MobSF) | Yes | `mobsfscan . --sarif`; MobSF Docker per release | Adopt |
| CodeQL | GitHub | Free for public repos (not re-verified) | SAST (Kotlin supported) | Yes | `github/codeql-action` (java-kotlin) | Adopt |
| Dependabot + dependency-submission | GitHub / Gradle | Free | SCA alerts + version PRs | Yes | `dependabot.yml` (gradle) + `gradle/actions/dependency-submission` | Adopt |
| OSV-Scanner | Google | Licence not confirmed on fetched page | SCA | Yes, after lockfiles | `osv-scanner scan -r .` (command not verified) | Adopt |
| OWASP Dependency-Check | OWASP | Apache-2.0 | SCA | Yes | `dependency-check-gradle` plugin + NVD key | Optional |
| gitleaks | gitleaks | MIT | Secrets | Yes (local) | pre-commit hook | Adopt (local) |

---

## Open questions / unverified

1. **F-Droid review queue time** before merge: no primary source. Only "24–48 hours after merge" is documented.
2. **How F-Droid reviewers rate the GitHub update check** in an `fdroid` flavour that removes it (expected: no anti-feature). Also, whether **NonFreeNet** is applied for GitHub API use. Both are reviewer judgement calls; no ruling found.
3. **Dependency Info Block:** the F-Droid rule comes from forum and issue threads, not a formal policy page.
4. **Whether the latest F-Droid build-tools recommendation is still 34**, versus newer apksigcopier support. The page says "for now".
5. **Google Play policy on mock-location provider apps** (`ACCESS_MOCK_LOCATION` with a `location` FGS): no policy page found. Ask in the Play declaration, or check the Developer Program Policy before submitting.
6. **Whether linking to an external APK** (rather than installing it) violates Device and Network Abuse: not explicit in policy text. Assume yes, and remove it from the Play flavour.
7. **Data safety treatment of the GGA position sent to a user-chosen NTRIP caster:** not explicit.
8. **2027 target-API requirement** (presumably API 37): not on the fetched page.
9. **Whether Play's 16 KB date** (1 Feb 2027 on the current page) differs from earlier announcements: only the current page was read.
10. **SentinelLABS analysis of BLA:** HTTP 429, not read. Its VirusTotal and "slowed but did not stop" claims come from search snippets only.
11. **CodeQL and GitHub code scanning pricing for public repos**, Gradle dependency verification, `LocationRequestCompat` and `SensorManager` batching APIs: cited from well-known doc URLs but not fetched in this session.
12. **OSV-Scanner licence and exact CLI syntax:** not confirmed on the fetched pages.
13. **MapLibre Android:** no consolidated performance guide found. Vulkan vs OpenGL ES benefit unverified.
14. **Whether usb-serial-for-android ships native libraries** (relevant to 16 KB): check with APK Analyzer.
15. **NTRIP-over-TLS ports and caster support** (2101 for plaintext is common practice per the task statement; TLS ports unverified).
16. **IzzyOnDroid** as a faster interim repo: its inclusion-policy page did not load (timeout); not evaluated.
17. **Play registration fee and identity-verification steps** for a new personal account: not researched.
