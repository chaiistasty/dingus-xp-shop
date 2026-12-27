"""Inspect economy v2 prices offline. Changes nothing in the input catalogue."""

import argparse
from collections import Counter
import json
from pathlib import Path


def inspect(data):
    if (
        data.get("schemaVersion"),
        data.get("economyVersion"),
        data.get("currency"),
        data.get("resalePercent"),
    ) != (1, 2, "xp_points", 50):
        raise ValueError("Expected schema 1, economy 2, xp_points and 50% resale")
    entries = data["entries"]
    if not isinstance(entries, list) or len(entries) > 5000:
        raise ValueError("Expected at most 5000 offers")
    seen = set()
    categories = Counter()
    for row in entries:
        key, quantity, price = row["id"], row["quantity"], row["buyXp"]
        if not isinstance(key, str) or not key.strip() or len(key) > 128 or key in seen:
            raise ValueError(f"Invalid or duplicate offer ID: {key}")
        seen.add(key)
        if type(quantity) is not int or not 1 <= quantity <= 64:
            raise ValueError(f"{key}: bundle must contain 1 to 64 items")
        if type(price) is not int or not 1 <= price <= 2**31 - 1:
            raise ValueError(f"{key}: buyXp must be a positive 32-bit integer")
        if type(row.get("enabled", True)) is not bool:
            raise ValueError(f"{key}: expected a boolean for enabled")
        if row.get("enabled", True):
            categories[row["category"]] += 1
    return dict(
        offers=len(entries),
        enabled=sum(categories.values()),
        categories=dict(categories),
    )


def quote(row, count):
    if not 1 <= count <= 2304 or not row.get("enabled", True):
        raise ValueError("Use an enabled offer and a count from 1 to 2304")
    total, size = row["buyXp"] * count, row["quantity"]
    return {
        "id": row["id"],
        "count": count,
        "buy": (total + size - 1) // size,
        "sell": total // (2 * size),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path)
    parser.add_argument("--offer")
    parser.add_argument("--count", type=int, default=1)
    args = parser.parse_args()
    try:
        data = json.loads(args.path.read_text(encoding="utf-8"))
        result = inspect(data)
        if args.offer:
            offers = {row["id"]: row for row in data["entries"]}
            result = quote(offers[args.offer], args.count)
        print(json.dumps(result, indent=2))
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
