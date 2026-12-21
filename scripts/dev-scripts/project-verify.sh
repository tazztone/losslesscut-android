#!/bin/bash
set -euo pipefail

echo "🔍 Running Lint, Unit Tests, and Coverage Report..."
./gradlew detekt testDebugUnitTest lint koverHtmlReport :core:domain:koverVerify :app:processReleaseMainManifest
MANIFEST=app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml
if grep -E "android\.permission\.(INTERNET|ACCESS_NETWORK_STATE)" "$MANIFEST"; then
  echo "❌ Release manifest contains a network permission."
  exit 1
fi
echo "✅ All checks passed successfully."
