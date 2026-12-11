# PartyPad build Makefile.
#
# Portable targets: build and test. The device-lab and release-upload tooling
# used during development lives outside the public repository.
#
# Requirements: JDK 21 (on PATH or via JAVA_HOME) and the Android SDK location
# in local.properties (sdk.dir=...) or ANDROID_HOME.

GRADLE := ./gradlew --console=plain

.DEFAULT_GOAL := help

.PHONY: help
help: ## List available targets
	@awk 'BEGIN{FS=":.*## "} /^[a-zA-Z0-9_-]+:.*## /{printf "  %-20s %s\n",$$1,$$2}' $(MAKEFILE_LIST)

.PHONY: debug
debug: ## Build the debug APK (io.github.alexolvin.partypad.debug)
	$(GRADLE) assembleDebug

.PHONY: rc
rc: ## Build the release APK (requires keystore.properties)
	$(GRADLE) assembleRelease

.PHONY: test
test: ## Run the JVM unit tests
	$(GRADLE) test

.PHONY: clean
clean: ## Delete build outputs
	$(GRADLE) clean