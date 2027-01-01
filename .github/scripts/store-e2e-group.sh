#!/usr/bin/env bash
# All native checks use the single build job's APKs. Each group gets its own emulator.
set -euo pipefail
case "${STORE_QA_GROUP:?Missing native QA group}" in
  catalog)
    python3 scripts/catalog-refresh-e2e.py
    ;;
  install-progress)
    python3 scripts/install-progress-e2e.py
    ;;
  offline-upgrade)
    # These three deliberately share one emulator: ordinary instrumentation leaves state for upgrade.
    python3 scripts/android-e2e.py
    python3 scripts/parental-state-e2e.py
    python3 scripts/upgrade-e2e.py
    ;;
  parental-owner)
    python3 scripts/parental-e2e.py
    ;;
  own-apps)
    python3 scripts/ownapps-e2e.py store
    ;;
  self-update)
    python3 scripts/self-update-e2e.py
    ;;
  factory-rollback)
    python3 scripts/factory-rollback-e2e.py
    ;;
  visibility)
    python3 scripts/visibility-e2e.py
    ;;
  production-smoke)
    python3 scripts/production-smoke-e2e.py
    ;;
  short)
    python3 scripts/parental-e2e.py link
    ;;
  *) echo "Unknown native QA group: $STORE_QA_GROUP" >&2; exit 1 ;;
esac
