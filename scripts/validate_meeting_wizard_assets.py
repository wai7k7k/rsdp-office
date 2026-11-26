"""Validate meeting-wizard image references against the user-confirmed PDF map."""
from pathlib import Path
import json
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "backend/src/main/resources/office/meeting-wizard/v1.3"
ASSETS = ROOT / "frontend/public/office/meeting-wizard/v1.3"
MAP = ROOT / "scripts/meeting-wizard/v1.3/asset-map.json"


def main():
    tree = json.loads((BASE / "decision-tree.json").read_text(encoding="utf-8"))
    presentations = json.loads((BASE / "card-presentations.json").read_text(encoding="utf-8"))
    confirmed = json.loads(MAP.read_text(encoding="utf-8"))
    assert confirmed["confirmation"]["status"] == "USER_CONFIRMED"

    index = {}
    for entry in confirmed["options"]:
        reference = f"参考图 {entry['referenceCode']}" if entry.get("referenceCode") else "布局示意"
        key = (entry["sourcePage"], entry["title"], reference)
        assert key not in index, f"Ambiguous mapping: {key}"
        index[key] = entry

    used = set()
    reference_count = 0

    def verify(page, title, reference, image_key):
        nonlocal reference_count
        mapping_key = (page, title, reference or "布局示意")
        assert mapping_key in index, f"No confirmed mapping: {mapping_key}"
        entry = index[mapping_key]
        assert entry["semanticReviewStatus"] == "USER_CONFIRMED"
        expected = entry["imageKey"] + ".webp"
        assert image_key == expected, f"{mapping_key}: {image_key} != {expected}"
        asset_path = ASSETS / expected
        assert asset_path.is_file(), f"Missing asset: {expected}"
        with Image.open(asset_path) as image:
            assert list(image.size) == entry["sourcePixelSize"], (
                f"Downsampled or wrong asset: {expected}: {image.size} != {entry['sourcePixelSize']}"
            )
        used.add(expected)
        reference_count += 1

    for node_id, node in tree["nodes"].items():
        targets = (presentations["nodes"][node_id]["byAreaBand"].values()
                   if node_id == "usage" else [presentations["nodes"][node_id]])
        for target in targets:
            for option in node["options"]:
                item = target["options"].get(option["id"])
                if not item or "imageKey" not in item:
                    continue
                verify(target["sourcePage"], option["label"], item["referenceLabel"], item["imageKey"])

    for review in presentations["reviews"].values():
        for variant in review["variants"]:
            verify(variant["sourcePage"], variant["usageLabel"], variant["referenceLabel"], variant["imageKey"])

    on_disk = {path.name for path in ASSETS.glob("*.webp")}
    assert on_disk == used, f"Asset mismatch: missing={used - on_disk}, stale={on_disk - used}"
    print(f"PASS: {reference_count} references match {len(used)} user-confirmed PDF images")


if __name__ == "__main__":
    main()
