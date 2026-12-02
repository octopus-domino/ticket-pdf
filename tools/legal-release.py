#!/usr/bin/env python3
"""Validate a locally approved release manifest and emit a transactional SQL import."""
import argparse
import hashlib
import json
from datetime import datetime
from pathlib import Path
import re
import sys
import uuid


TYPES = {
    "TERMS_OF_USE", "LICENSING_POLICY", "PRIVACY_POLICY", "SOFTWARE_LICENSE",
    "COMMERCIAL_TERMS", "THIRD_PARTY_NOTICES",
}
EDITION = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,39}")
LOCALE = re.compile(r"[a-z]{2,3}(?:-[a-z0-9]{2,8})?")
CONTACT = re.compile(r"[^@\s{}<>]+@[^@\s{}<>]+\.[^@\s{}<>]+")
DRAFT_MARKERS = ("{{", "\r", "\ufeff", "\x00", "<!--", "Проект — не вступил в силу", "Draft — not in force")


def timestamp(value):
    parsed = datetime.fromisoformat(value)
    if parsed.utcoffset() is None:
        raise ValueError("publication and effective timestamps require a timezone")
    return parsed


def quote(text):
    return "'" + text.replace("'", "''") + "'"


def prepare(manifest_path):
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    approval = manifest["approvalReference"]
    if (manifest["product"] != "CODOC" or manifest["status"] != "APPROVED"
            or not isinstance(approval, str) or not approval.strip() or len(approval) > 200
            or any(marker in approval for marker in DRAFT_MARKERS)):
        raise ValueError("an approved CoDoc release manifest is required")
    roles = manifest["roles"]
    holder = roles["rightsholder"]
    contact = manifest["contactEmail"]
    if (not isinstance(holder, str) or not holder.strip()
            or any(marker in holder for marker in DRAFT_MARKERS)
            or holder != roles["serviceOperator"] or holder != roles["dataController"]
            or not isinstance(contact, str) or not CONTACT.fullmatch(contact)):
        raise ValueError("confirmed matching CoDoc roles and one official contact are required")
    entries = manifest["documents"]
    if not isinstance(entries, list) or not entries:
        raise ValueError("at least one approved document is required")
    root = manifest_path.parent.resolve()
    editions = {}
    seen = set()
    ids = set()
    rows = []
    for item in entries:
        type_, version, locale = (item[key] for key in ("type", "version", "locale"))
        if type_ not in TYPES or not EDITION.fullmatch(version) or not LOCALE.fullmatch(locale):
            raise ValueError("invalid document type, version or locale")
        id_ = str(uuid.UUID(item["id"]))
        if id_ in ids:
            raise ValueError("duplicate document ID")
        ids.add(id_)
        requires = item["requiresAcceptance"]
        if type(requires) is not bool or requires and type_ != "TERMS_OF_USE":
            raise ValueError("only the combined terms may require acceptance")

        published = timestamp(item["publishedAt"])
        effective = timestamp(item["effectiveAt"])
        if effective < published:
            raise ValueError("effectiveAt precedes publishedAt")
        options = (effective, requires)
        if editions.setdefault((type_, version), options) != options or (type_, version, locale) in seen:
            raise ValueError("inconsistent or duplicate edition locale")
        seen.add((type_, version, locale))

        artifact = (root / item["file"]).resolve(strict=True)
        if not artifact.is_relative_to(root):
            raise ValueError("artifact must be under the manifest directory")
        if artifact.stat().st_size > 200_000:
            raise ValueError("document exceeds 200,000 bytes")
        data = artifact.read_bytes()
        content = data.decode("utf-8")
        if (not content.strip() or not content.endswith("\n") or content.endswith("\n\n")
                or any(marker in content for marker in DRAFT_MARKERS)):
            raise ValueError("document contains draft material or noncanonical bytes")
        digest = hashlib.sha256(data).hexdigest()
        if digest != item["sha256"] or type(item["byteLength"]) is not int or len(data) != item["byteLength"]:
            raise ValueError("approved SHA-256 or byte length differs from artifact")
        values = [id_, type_, version, locale, digest, content, "PUBLISHED",
                  published.isoformat(), effective.isoformat()]
        rows.append("(" + ", ".join(map(quote, values)) + ", "
                    + str(requires).upper() + ", " + quote(approval) + ")")

    return (
        "BEGIN;\nSET LOCAL standard_conforming_strings = on;\n"
        "SELECT id FROM legal_publication_lock WHERE id = 1 FOR UPDATE;\n"
        "INSERT INTO legal_document_versions (id, document_type, version, locale, content_hash, "
        "content, status, published_at, effective_at, requires_acceptance, approval_reference) VALUES\n"
        + ",\n".join(rows) + ";\nCOMMIT;\n"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        sql = prepare(args.manifest)
        with args.output.open("x", encoding="utf-8", newline="\n") as output:
            output.write(sql)
    except (OSError, KeyError, TypeError, ValueError) as error:
        sys.exit(f"Release rejected: {error}")
