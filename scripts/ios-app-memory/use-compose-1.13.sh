#!/usr/bin/env bash
# Turns the checkout into the Compose 1.13.0 build, for the measurement's second
# leg: the two version lines, and the one import 1.13's Material 3 asks for.
# Each edit has to take, or nothing is measured. bash 3.2 safe.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
screen=sharedUI/src/commonMain/kotlin/org/olcbox/app/ui/features/locations/LocationSettingsScreen.kt
perl -pi -e 's/^compose-multiplatform = ".*"/compose-multiplatform = "1.13.0"/; s/^material3 = ".*"/material3 = "1.13.0"/' gradle/libs.versions.toml
perl -pi -e 's/^(import androidx\.compose\.material3\.ExperimentalMaterial3Api)$/$1\nimport androidx.compose.material3.ExposedDropdownMenu/' "$screen"
grep -qx 'compose-multiplatform = "1.13.0"' gradle/libs.versions.toml
grep -qx 'material3 = "1.13.0"' gradle/libs.versions.toml
[ "$(grep -cx 'import androidx.compose.material3.ExposedDropdownMenu' "$screen")" = 1 ]
