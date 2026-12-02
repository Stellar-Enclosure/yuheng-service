#!/usr/bin/env python3
"""Validate the actual fixed-route JVM fixture against the approved offline Gateway API CRD."""

import argparse
import hashlib
import itertools
import json
from pathlib import Path

from jsonschema import Draft7Validator
import yaml


GATEWAY_CRD_SHA256 = "356c2b8e286a964dc20995435659ad1095386329974793af10bbfe3eff977fe5"
BASE_ROUTES = {"entry", "portal", "auth"}
CHILD_ROUTES = {"tianquan-jianshen": "jianshen", "yuheng": "yuheng", "tianshu": "tianshu"}


def close_known_fields(value):
    if isinstance(value, list):
        return [close_known_fields(child) for child in value]
    if isinstance(value, dict):
        result = {key: close_known_fields(child) for key, child in value.items()}
        if result.get("type") == "object" and result.get("properties") and not result.get("x-kubernetes-preserve-unknown-fields"):
            result.setdefault("additionalProperties", False)
        return result
    return value


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify(fixture_file, crd_file):
    raw_crd = crd_file.read_bytes()
    require(hashlib.sha256(raw_crd).hexdigest() == GATEWAY_CRD_SHA256, "unexpected Gateway API CRD checksum")
    crd = next(doc for doc in yaml.safe_load_all(raw_crd) if doc and doc.get("kind") == "CustomResourceDefinition"
               and doc["spec"]["names"]["kind"] == "HTTPRoute")
    version = next(item for item in crd["spec"]["versions"] if item["name"] == "v1" and item["served"])
    validate = Draft7Validator(close_known_fields(version["schema"]["openAPIV3Schema"])).validate
    fixtures = json.loads(fixture_file.read_text(encoding="utf-8"))
    expected = {frozenset({"portal", *members}) for count in range(4)
                for members in itertools.combinations(CHILD_ROUTES, count)}
    observed = set()
    stopped = 0
    route_count = 0
    for case in fixtures:
        apps = frozenset(case["applications"])
        routes = case["routes"]
        if case["enabled"] is False:
            require(not apps and not routes, "disabled tenant has published routes")
            stopped += 1
            continue
        require(case["enabled"] is True and apps in expected and apps not in observed, "unexpected or duplicate app subset")
        observed.add(apps)
        suffixes = {route["metadata"]["name"].split("-")[-1] for route in routes}
        require(suffixes == BASE_ROUTES | {CHILD_ROUTES[child] for child in apps - {"portal"}}
                and len(routes) == len(suffixes), f"incorrect stable names for {sorted(apps)}")
        for route in routes:
            validate(route)
        route_count += len(routes)
    require(observed == expected and stopped == 1, "missing app subsets or full disable case")
    print(f"PASS: {route_count} emitted HTTPRoutes across {len(observed)} enabled subsets; whole-tenant withdrawal emits zero")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("route_fixture", type=Path)
    parser.add_argument("gateway_crd", type=Path)
    args = parser.parse_args()
    verify(args.route_fixture, args.gateway_crd)


if __name__ == "__main__":
    main()
