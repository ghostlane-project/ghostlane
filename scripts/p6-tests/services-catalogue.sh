#!/usr/bin/env bash
# The catalogue of services (scripts/services/): its generator does what it says,
# on sources made up in the test, and the three Kotlin files in the tree are what
# services.lock says was made, not what somebody typed into them. No network.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
python3 -I "$root/scripts/services/test_services.py"
python3 -I "$root/scripts/services/services.py" check
