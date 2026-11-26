"""Build V1.3 meeting-card presentation metadata and image assets.

The decision tree remains the branching authority. This script only joins its
node/option IDs to the supplied V1.3 workbook copy and confirmed PDF asset map.
Images use their original embedded resolution; confirmed names provide the mapping, not content-stream order.

Usage (with the Codex bundled Python):
  python scripts/build_meeting_wizard_presentations.py \
    --workbook /path/会议空间决策卡_V1.3_横向决策树.xlsx \
    --pdf /path/会议空间全套图文选项卡_V1.3.pdf
"""
from __future__ import annotations

import argparse
import io
import json
import re
from collections import defaultdict
from pathlib import Path

import openpyxl
from PIL import Image
from pypdf import PdfReader


ROOT = Path(__file__).resolve().parents[1]
TREE_PATH = ROOT / "backend/src/main/resources/office/meeting-wizard/v1.3/decision-tree.json"
OUTPUT_PATH = ROOT / "backend/src/main/resources/office/meeting-wizard/v1.3/card-presentations.json"
ASSET_DIR = ROOT / "frontend/public/office/meeting-wizard/v1.3"
ASSET_MAP_PATH = ROOT / "scripts/meeting-wizard/v1.3/asset-map.json"

AREA_LABELS = {"micro": "微型", "small": "小型", "medium": "中型"}
AREA_BANDS = {"微型": "MICRO", "小型": "SMALL", "中型": "MEDIUM"}
USAGE_LABELS = {
    "round_table": "圆桌洽谈",
    "formal_meeting": "正式会议",
    "video_meeting": "视频会议",
    "high_table": "高桌讨论",
}


def lines(text: str) -> list[str]:
    return [line.strip() for line in text.splitlines() if line.strip()]


def after(lines_: list[str], needle: str, default: str = "") -> str:
    try:
        return lines_[lines_.index(needle) + 1]
    except (ValueError, IndexError):
        return default


def reference_after(lines_: list[str], label: str) -> str:
    for index, line in enumerate(lines_):
        if line != label:
            continue
        for candidate in lines_[index + 1:index + 5]:
            if candidate == "布局示意" or candidate.startswith("参考图 "):
                return candidate
    return ""


def node_source(node_id: str) -> tuple[str, str]:
    area = AREA_LABELS[node_id.split("_", 1)[0]]
    usage = next(label for key, label in USAGE_LABELS.items() if f"_{key}_" in node_id)
    return area, usage


def workbook_groups(path: Path):
    sheet = openpyxl.load_workbook(path, read_only=True, data_only=True)["选项文案"]
    groups = defaultdict(list)
    for row in sheet.iter_rows(min_row=6, values_only=True):
        area, usage, stage, question, order, label, description, _kind, _condition, image, current, _next = row
        if area not in AREA_BANDS:
            continue
        groups[(area, usage, stage)].append({
            "question": question,
            "order": order,
            "label": label,
            "description": description or "",
            "sourceImage": image or "",
            "sourceNode": current or "",
        })
    return groups


def find_page(texts: dict[int, str], area: str, question: str, labels: list[str]) -> int:
    matches = []
    for page, text in texts.items():
        if f"会议室  /  {area}" not in text or question not in text:
            continue
        if all(label in text for label in labels):
            matches.append(page)
    if not matches:
        raise ValueError(f"PDF page not found: {area} / {question} / {labels}")
    return matches[0]


def load_asset_map(path: Path = ASSET_MAP_PATH) -> tuple[dict, dict]:
    data = json.loads(path.read_text(encoding="utf-8"))
    confirmation = data.get("confirmation", {})
    if confirmation.get("status") != "USER_CONFIRMED":
        raise ValueError(f"Asset map has not been visually confirmed: {path}")
    index = {}
    for entry in data["options"]:
        reference = f"参考图 {entry['referenceCode']}" if entry.get("referenceCode") else "布局示意"
        key = (entry["sourcePage"], entry["title"], reference)
        if key in index:
            raise ValueError(f"Ambiguous confirmed asset mapping: {key}")
        index[key] = entry
    return data, index


def mapped_asset(asset_index: dict, page: int, title: str, reference: str) -> dict:
    key = (page, title, reference or "布局示意")
    if key not in asset_index:
        raise ValueError(f"Confirmed PDF asset not found: {key}")
    return asset_index[key]


def asset_filename(entry: dict) -> str:
    return entry["imageKey"] + ".webp"


def save_mapped_assets(pdf: Path, entries) -> None:
    """Save original embedded artwork using confirmed image names, never enumeration order."""
    ASSET_DIR.mkdir(parents=True, exist_ok=True)
    entries = list(entries)
    expected = {asset_filename(entry) for entry in entries}
    reader = PdfReader(str(pdf))
    embedded_by_page = {}
    for page_number in {entry["sourcePage"] for entry in entries}:
        embedded_by_page[page_number] = {
            Path(image.name).stem: image for image in reader.pages[page_number - 1].images
        }
    for entry in entries:
        source_name = entry.get("sourceImageName")
        source = embedded_by_page[entry["sourcePage"]].get(source_name)
        if source is None:
            raise ValueError(f"Original embedded image not found: page {entry['sourcePage']} / {source_name}")
        with Image.open(io.BytesIO(source.data)) as original:
            if tuple(entry.get("sourcePixelSize", original.size)) != original.size:
                raise ValueError(f"Embedded image size changed: {source_name} / page {entry['sourcePage']}")
            original.convert("RGB").save(
                ASSET_DIR / asset_filename(entry), "WEBP", quality=95, method=6
            )
    for stale in {path.name for path in ASSET_DIR.glob("*.webp")} - expected:
        (ASSET_DIR / stale).unlink()

def review_variant(page: int, text: str, image_key: str) -> dict:
    lines_ = lines(text)
    breadcrumb = next(index for index, line in enumerate(lines_) if re.search(r"/\s+需求核对$", line))
    following = lines_[breadcrumb + 1:]
    standing = any(line.startswith("已选全程站谈") for line in following[:2])
    content = [line for line in following if not line.startswith("已选全程站谈")]
    if content[0].startswith("补全对本方案"):
        question = "核对人数、原有家具与现场条件"
        intro = content[0]
    else:
        question = content[0]
        intro = content[1]
    confirm_index = lines_.index("请确认")
    trial_index = next(index for index in range(confirm_index + 1, len(lines_)) if lines_[index].startswith("试排参考"))
    questions = lines_[confirm_index + 1:trial_index]
    trial = lines_[trial_index].removeprefix("试排参考").strip()
    usage_label = re.split(r"\s+/\s+需求核对", lines_[breadcrumb])[0]
    reference = ""
    for index, line in enumerate(lines_):
        if line == usage_label:
            reference = next((candidate for candidate in lines_[index + 1:index + 4]
                              if candidate == "布局示意" or candidate.startswith("参考图 ")), "")
    return {
        "type": "REVIEW",
        "title": "需求核对",
        "stepType": "需求核对",
        "usageLabel": usage_label,
        "question": question,
        "intro": intro,
        "questions": questions,
        "trialHint": trial,
        "matchNote": "核清保留物、采购范围和硬条件。以候选桌椅的实际规格复排，确认能落位后再展示配置与数量。",
        "sourcePage": page,
        "imageKey": image_key,
        "referenceLabel": reference,
        "standingOnly": standing,
        "observerMode": ("CHAIRS_WITH_DESKS" if "条桌" in question else ("CHAIRS" if "旁听" in question else "NONE")),
    }


def build(workbook: Path, pdf: Path) -> None:
    tree = json.loads(TREE_PATH.read_text(encoding="utf-8"))
    groups = workbook_groups(workbook)
    asset_map, asset_index = load_asset_map()
    reader = PdfReader(str(pdf))
    texts = {index: page.extract_text() or "" for index, page in enumerate(reader.pages, 1)}
    presentations = {
        "version": "V1.3",
        "source": "会议空间全套图文选项卡_V1.3.pdf",
        "assetMapping": {
            "status": asset_map["confirmation"]["status"],
            "confirmedOn": asset_map["confirmation"]["confirmedOn"],
            "sourcePdfSha256": asset_map["confirmation"]["sourcePdfSha256"],
        },
        "nodes": {},
        "reviews": {},
    }
    used_assets = {}
    pending = []

    for node_id, node in tree["nodes"].items():
        if node_id == "usage":
            presentation = {"byAreaBand": {}}
            for area, band in AREA_BANDS.items():
                group = groups[(area, "各用途", "使用方式")]
                labels = [option["label"] for option in node["options"]
                          if band in option.get("areaBands", [])]
                page = find_page(texts, area, group[0]["question"], labels)
                pending.append((node_id, band, node, group, page, presentation["byAreaBand"]))
            presentations["nodes"][node_id] = presentation
            continue
        area, usage = node_source(node_id)
        group = groups[(area, usage, node["title"])]
        labels = [option["label"] for option in node["options"] if option["id"] != "SYSTEM_PREFERENCE"]
        page = find_page(texts, area, group[0]["question"], labels)
        target = {}
        pending.append((node_id, None, node, group, page, target))
        presentations["nodes"][node_id] = target

    for branch_key, branch in tree["branches"].items():
        area = branch["areaBand"]
        area_label = next(key for key, value in AREA_BANDS.items() if value == area)
        usage_label = branch["usageLabel"]
        variants = []
        for page, text in texts.items():
            if f"会议室  /  {area_label}" not in text:
                continue
            if not re.search(re.escape(usage_label) + r"\s+/\s+需求核对", text):
                continue
            variants.append((page, text))
        if not variants:
            raise ValueError(f"Review page not found: {branch_key}")
        presentations["reviews"][branch_key] = {"variants": [
            {"page": page, "text": text} for page, text in variants
        ]}

    for node_id, band, node, group, page, target in pending:
        if band is not None:
            target = target.setdefault(band, {})
        lines_ = lines(texts[page])
        question = group[0]["question"]
        target.update({
            "question": question,
            "intro": after(lines_, question),
            "sourcePage": page,
            "options": {},
        })
        if node_id != "usage":
            area_key, usage_key = node_source(node_id)
            band_key = AREA_BANDS[area_key]
            usage_id = next(key for key, value in USAGE_LABELS.items() if value == usage_key).upper()
            target["trialHint"] = tree["branches"][band_key + ":" + usage_id]["trialSeatText"]
        for option in node["options"]:
            if band is not None and band not in option.get("areaBands", []):
                continue
            rows = [row for row in group if row["label"] == option["label"]]
            if not rows and option["id"] != "SYSTEM_PREFERENCE":
                raise ValueError(f"Workbook option not found: {node_id} / {option['label']}")
            row = rows[0] if rows else {"description": "客户授权本题由系统搭配。"}
            item = {
                "description": row["description"],
                "referenceLabel": reference_after(lines_, option["label"]),
            }
            if option["id"] == "SYSTEM_PREFERENCE":
                item["displayLabel"] = "款式无偏好，按空间搭配"
            else:
                asset = mapped_asset(asset_index, page, option["label"], item["referenceLabel"])
                item["imageKey"] = asset_filename(asset)
                used_assets[asset["draftKey"]] = asset
            target["options"][option["id"]] = item

    for branch_key in tree["branches"]:
        review = presentations["reviews"][branch_key]
        variants = []
        for raw in review["variants"]:
            page, text = raw["page"], raw["text"]
            variant = review_variant(page, text, "")
            asset = mapped_asset(asset_index, page, variant["usageLabel"], variant["referenceLabel"])
            variant["imageKey"] = asset_filename(asset)
            used_assets[asset["draftKey"]] = asset
            variants.append(variant)
        presentations["reviews"][branch_key] = {"variants": variants}

    save_mapped_assets(pdf, used_assets.values())
    OUTPUT_PATH.write_text(json.dumps(presentations, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {OUTPUT_PATH.relative_to(ROOT)}: {len(presentations['nodes'])} nodes, "
          f"{len(presentations['reviews'])} review branches, {len(used_assets)} confirmed images")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--workbook", type=Path, required=True)
    parser.add_argument("--pdf", type=Path, required=True)
    args = parser.parse_args()
    build(args.workbook, args.pdf)
