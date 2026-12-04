"""Check the pinned field review against the two Gateway dialects and optional FastAPI schema."""
import csv
import hashlib
import json

COHORTS = {"transport": 82, "inbound": 69, "source": 48}
SECTIONS = {"Gateway standalone": ["methods"], "Gateway both": ["methods", "x-canonical-methods"],
            "Gateway authority override/extension": ["x-canonical-methods"], "Gateway notification": ["x-notifications"],
            "Gateway server request": ["x-server-requests"]}


def resolve(schema, doc):
    ref = schema.get("$ref")
    return doc["components"]["schemas"][ref.split("/")[-1]] if ref else schema


def shape(schema, doc):
    return list(resolve(schema, doc).get("properties", {}))


def names(fields):
    return ", ".join(dict.fromkeys(fields)) or "—"


def fields_for(key, gateway, openapi=None):
    family, method, route = key
    if family in SECTIONS:
        inputs, outputs = [], []
        for section in SECTIONS[family]:
            record = next(row for row in gateway[section] if row["name"] == route)
            inputs.append(names(f for param in record.get("params", []) for f in shape(param["schema"], gateway)))
            outputs.append(names(shape(record.get("result", {}).get("schema", {}), gateway)))
        return " | ".join(inputs), " | ".join(outputs)
    if method == "WS":
        return "Gateway ticket, framing and RPC envelopes", "events, requests, results and errors"
    if openapi is None:
        return None
    spec = openapi["paths"][route.replace(":path", "")][method.lower()]
    params = [p["name"] for p in spec.get("parameters", [])]
    for content in spec.get("requestBody", {}).get("content", {}).values():
        params.extend(shape(content["schema"], openapi))
    response = spec.get("responses", {}).get("200", {}).get("content", {})
    output = [field for content in response.values() for field in shape(content.get("schema", {}), openapi)]
    return names(params), names(output) if output else "See handler (no enumerated response fields)"


def read_review(root, source, gateway, openapi=None):
    with (root / "docs/api/mobile-field-review.tsv").open() as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    counts = {k: sum(r["Earlier evidence"] == k for r in rows) for k in COHORTS}
    if counts != COHORTS or len(rows) != sum(COHORTS.values()):
        raise ValueError(f"Incorrect baseline field-review cohorts: {counts}")
    identities = sorted("\t".join(r[k] for k in ("Earlier evidence", "Surface", "Method", "Wire name")) for r in rows)
    if hashlib.sha256("\n".join(identities).encode()).hexdigest() != "356bbb6eac3e1613ef059981de50a9bc3a77b9420583cde687b4fd4c4faba07d":
        raise ValueError("Review identities differ from the original 199 source-evidence rows")
    results = {}
    for row in rows:
        key = tuple(row[k] for k in ("Surface", "Method", "Wire name"))
        if key in results or not row["Workflow"]:
            raise ValueError(f"Duplicate or empty field review: {key}")
        for filename in (row["Android implementation"], row["UI or consumer"]):
            if filename != "Browser infrastructure" and not (source / filename).is_file():
                raise ValueError(f"Missing Android source for {key}: {filename}")
        level, test = row["Verification"], row["Example test"]
        if level == "Contract and source":
            if test != "—":
                raise ValueError(f"Unexpected test citation for {key}")
        elif level in {"Live fixture", "Wire fixture", "Request construction"}:
            cls, method_name = test.split("#")
            testfile = root / "app/src/test/java/me/zerot2/talaria" / (cls + ".kt")
            if not testfile.is_file() or f"fun {method_name}(" not in testfile.read_text():
                raise ValueError(f"Missing cited test for {key}: {test}")
        else:
            raise ValueError(f"Unknown verification level for {key}: {level}")
        fields = fields_for(key, gateway, openapi)
        if fields and fields != (row["Declared inputs"], row["Declared result fields"]):
            raise ValueError(f"Declared fields changed for {key}")
        results[key] = row
    return results


def verify_test_results(rows, report):
    """Match each cited method to a passing case in the same test-environment run."""
    cases = {}
    for row in rows:
        if row["Verification"] == "Contract and source":
            continue
        cls, method = row["Example test"].split("#")
        lane = cls.split("/")[-1] if row["Verification"] == "Live fixture" else "unit"
        if lane not in cases:
            file = report / (lane + ".json")
            if not file.is_file():
                raise ValueError(f"Missing test results for {lane} in {report}")
            cases[lane] = {(case["class"], case["name"]): case["status"] for case in json.loads(file.read_text())}
        identity = ("me.zerot2.talaria." + cls.replace("/", "."), method)
        if cases[lane].get(identity) != "passed":
            raise ValueError(f"{row['Wire name']} needs a passing {cls}#{method} in {lane}")
