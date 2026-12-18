"""Deprecated entrypoint for the current immutable infrastructure inspection."""
from __future__ import annotations

import sys

from inspect_infrastructure import main as inspect_infrastructure


def main() -> int:
    if any(argument == "--signal" or argument.startswith("--signal=") for argument in sys.argv[1:]):
        print("--signal is retired. Use inspect_infrastructure.py with a fresh --run-id; "
              "the optional Signal JSON fixture is documented separately in verification/README.md.",
              file=sys.stderr)
        return 2
    print("inspect_artifacts.py is deprecated; delegating to inspect_infrastructure.py. "
          "Results use fresh evidence/p0/<run-id> directories.", file=sys.stderr)
    return inspect_infrastructure()


if __name__ == "__main__":
    raise SystemExit(main())
