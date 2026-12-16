import re
import sys
from collections import Counter

STATES = [
    ("waitingAnswer", "AirlineClient.get"),
    ("waitingPermit", "Semaphore.tryAcquire"),
    ("idle", "ThreadPoolExecutor.getTask"),
]


def classify(block):
    if "DelayedWorkQueue" in block:
        return None
    for state, marker in STATES:
        if marker in block:
            return state
    return "running"


def main():
    dump = sys.stdin.read()
    counts = Counter()
    for block in re.split(r"\n\s*\n", dump):
        header = block.lstrip().splitlines()[0] if block.strip() else ""
        if not re.match(r'"pool-\d+-thread-\d+"', header):
            continue
        state = classify(block)
        if state is not None:
            counts[state] += 1
    print(", ".join(f"{state}={counts[state]}" for state, _ in STATES + [("running", "")]))


if __name__ == "__main__":
    main()
