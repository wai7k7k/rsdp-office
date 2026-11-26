"""Build V1.3 meeting-card presentation metadata and image assets.

The decision tree remains the branching authority. This script only joins its
node/option IDs to the supplied V1.3 workbook copy and PDF artwork.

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


def save_page_images(reader: PdfReader, page_numbers: set[int]) -> dict[tuple[int, int], str]:
    ASSET_DIR.mkdir(parents=True, exist_ok=True)
    expected = {path.name for path in ASSET_DIR.glob("*.webp")}
    used = set()
    result = {}
    for page_number in sorted(page_numbers):
        for index, image in enumerate(reader.pages[page_number - 1].images, 1):
            key = f"p{page_number:03d}-{index}.webp"
            output = ASSET_DIR / key
            with Image.open(io.BytesIO(image.data)) as source:
                source.convert("RGB").save(output, "WEBP", quality=88, method=6)
            result[(page_number, index)] = key
            used.add(key)
    for stale in expected - used:
        (ASSET_DIR / stale).unlink()
    return result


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
    reader = PdfReader(str(pdf))
    texts = {index: page.extract_text() or "" for index, page in enumerate(reader.pages, 1)}
    presentations = {"version": "V1.3", "source": "会议空间全套图文选项卡_V1.3.pdf", "nodes": {}, "reviews": {}}
    required_pages = set()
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
                required_pages.add(page)
            presentations["nodes"][node_id] = presentation
            continue
        area, usage = node_source(node_id)
        group = groups[(area, usage, node["title"])]
        labels = [option["label"] for option in node["options"] if option["id"] != "SYSTEM_PREFERENCE"]
        page = find_page(texts, area, group[0]["question"], labels)
        target = {}
        pending.append((node_id, None, node, group, page, target))
        presentations["nodes"][node_id] = target
        required_pages.add(page)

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
            required_pages.add(page)
            variants.append((page, text))
        if not variants:
            raise ValueError(f"Review page not found: {branch_key}")
        presentations["reviews"][branch_key] = {"variants": [
            {"page": page, "text": text} for page, text in variants
        ]}

    assets = save_page_images(reader, required_pages)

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
        numeric_options = [row for row in group if isinstance(row["order"], int)]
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
                image_index = next(index for index, candidate in enumerate(numeric_options, 1)
                                   if candidate["label"] == option["label"])
                image_key = assets.get((page, image_index))
                if not image_key:
                    raise ValueError(f"PDF image not found: page {page}, option {image_index}")
                item["imageKey"] = image_key
            target["options"][option["id"]] = item

    for branch_key in tree["branches"]:
        review = presentations["reviews"][branch_key]
        variants = []
        for raw in review["variants"]:
            page, text = raw["page"], raw["text"]
            variants.append(review_variant(page, text, assets[(page, 1)]))
        presentations["reviews"][branch_key] = {"variants": variants}

    OUTPUT_PATH.write_text(json.dumps(presentations, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {OUTPUT_PATH.relative_to(ROOT)}: {len(presentations['nodes'])} nodes, "
          f"{len(presentations['reviews'])} review branches, {len(assets)} images")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--workbook", type=Path, required=True)
    parser.add_argument("--pdf", type=Path, required=True)
    args = parser.parse_args()
    build(args.workbook, args.pdf)
