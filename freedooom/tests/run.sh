#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
mkdir -p build/checks
javac --release 11 -d build/checks \
  src/MiniJson.java \
  src/ActivityLog.java \
  src/ParallelRangeFetcher.java \
  src/StreamSniffer.java \
  src/MediaIdentity.java \
  src/ProviderHealth.java \
  src/StreamBackend.java \
  src/BackendResolver.java \
  src/MovieSources.java \
  src/RecommendationEngine.java \
  src/CatalogRecommender.java \
  tests/{ActivityChecks,PlaybackWatch,Checks,LiveSources,Providers,RankingChecks,ProviderAudit,StrictPlayback}.java
java -ea -cp build/checks com.freedooom.tv.Checks
java -ea -cp build/checks com.freedooom.tv.ActivityChecks
java -ea -cp build/checks com.freedooom.tv.RankingChecks
"${PYTHON:-python3}" tests/providers.py
if [ -n "${PYTHON:-}" ] || python3 -c "import playwright" 2>/dev/null; then
  "${PYTHON:-python3}" tests/navigation.py
  "${PYTHON:-python3}" tests/site.py
elif command -v uv >/dev/null 2>&1; then
  uv run --with playwright python3 tests/navigation.py
  uv run --with playwright python3 tests/site.py
else
  python3 tests/navigation.py
  python3 tests/site.py
fi
