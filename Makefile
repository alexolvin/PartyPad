# PartyPad build-host Makefile.
#
# The four one-command targets required by the TZ:
#   make debug-device      build + stage + broker install + launch
#   make e2e               run the e2e suite (P0: T-P0-1/3/4/5 via the PhoneBroker)
#   make gates             run all gates + self-tests (G1..G11)
#   make release-internal  build AAB + stage + upload to the Play internal track
#
# The Android SDK is located via app/../local.properties (sdk.dir). JAVA_HOME is
# taken from the environment (set by ~/.partypad/env.sh) or the default below.

export JAVA_HOME ?= ${HOME}/.opt/jdk21

GRADLE := ./gradlew --console=plain
DIST   := dist

.DEFAULT_GOAL := help

.PHONY: help
help: ## List available targets
	@awk 'BEGIN{FS=":.*## "} /^[a-zA-Z0-9_-]+:.*## /{printf "  %-20s %s\n",$$1,$$2}' $(MAKEFILE_LIST)

.PHONY: debug
debug: ## Build the debug APK (io.github.alexolvin.partypad.debug)
	$(GRADLE) assembleDebug

.PHONY: rc
rc: ## Build the release APK (io.github.alexolvin.partypad)
	$(GRADLE) assembleRelease

.PHONY: release
release: ## Build the release AAB (for the store)
	$(GRADLE) bundleRelease

.PHONY: stage-debug
stage-debug: debug ## Stage the debug APK + sha256 into dist/
	@mkdir -p $(DIST)
	@cp app/build/outputs/apk/debug/app-debug.apk $(DIST)/app-debug.apk
	@( cd $(DIST) && sha256sum app-debug.apk > app-debug.apk.sha256 )

.PHONY: stage-release
stage-release: rc release ## Stage the release APK + AAB + sha256 into dist/
	@mkdir -p $(DIST)
	@cp app/build/outputs/apk/release/app-release.apk $(DIST)/app-release.apk
	@cp app/build/outputs/bundle/release/app-release.aab $(DIST)/app-release.aab
	@( cd $(DIST) && sha256sum app-release.apk > app-release.apk.sha256 )
	@( cd $(DIST) && sha256sum app-release.aab > app-release.aab.sha256 )

.PHONY: preview
preview: ## Build the preview APK (io.github.alexolvin.partypad.preview, debug-signed, U0)
	$(GRADLE) assemblePreview

.PHONY: stage-preview
stage-preview: preview ## Stage the preview APK + sha256 into dist/
	@mkdir -p $(DIST)
	@cp app/build/outputs/apk/preview/app-preview.apk $(DIST)/app-preview.apk
	@( cd $(DIST) && sha256sum app-preview.apk > app-preview.apk.sha256 )

.PHONY: debug-device
debug-device: stage-debug ## Build + stage + install via broker + launch
	@python3 tools/pb/pb.py install $(DIST)/app-debug.apk app
	@python3 tools/pb/pb.py launch

.PHONY: e2e
e2e: stage-e2e ## Run the e2e suite (P0: T-P0-1/3/4/5)
	@bash tools/e2e/run_e2e.sh

.PHONY: fixtures-assets
fixtures-assets: ## Sync e2e audio fixtures into app assets (P4 instrumented tests)
	@mkdir -p app/src/debug/assets/fixtures
	@cp -f tools/fixtures/audio/metro_44k16.flac \
	       tools/fixtures/audio/metro_96k24.flac \
	       tools/fixtures/audio/metro_44k16_noseek.flac \
	       tools/fixtures/audio/metro_vbr.mp3 \
	       tools/fixtures/audio/metro_cbr.mp3 \
	       tools/fixtures/audio/metro.m4a \
	       tools/fixtures/audio/metro.ogg \
	       tools/fixtures/audio/metro.opus \
	       tools/fixtures/audio/metro.wav \
	       app/src/debug/assets/fixtures/
	@python3 tools/e2e/gen_ladder_wav.py
	@python3 tools/e2e/gen_metro_300s.py

.PHONY: fixtures-demo-assets
fixtures-demo-assets: ## Sync the U3 demo avatars into debug assets (U3DemoGridTest reads them from the APK)
	@mkdir -p app/src/debug/assets/demo/avatars
	@cp -f design/demo/avatars/avatar-*.png app/src/debug/assets/demo/avatars/

# Assets are synced BEFORE the APK build so the packaged APK carries them
# (instrumented tests read fixtures via the app context's assets).
.PHONY: stage-e2e
stage-e2e: fixtures-assets fixtures-demo-assets debug ## Build app + androidTest, stage both into dist/ for the e2e driver
	$(GRADLE) assembleDebugAndroidTest
	@mkdir -p $(DIST)
	@cp app/build/outputs/apk/debug/app-debug.apk $(DIST)/app-debug.apk
	@cp app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk $(DIST)/app-debug-androidTest.apk
	@( cd $(DIST) && sha256sum app-debug.apk > app-debug.apk.sha256 )

.PHONY: gates
gates: ## Run all gates + self-tests
	@bash tools/gates/run_all.sh

.PHONY: fixtures
fixtures: ## (Re)generate the deterministic test fixtures
	@python3 tools/fixtures/gen_fixtures.py

.PHONY: release-internal
release-internal: stage-release ## Build AAB + stage + upload to the Play internal track
	@bash tools/publish/internal_track.sh
