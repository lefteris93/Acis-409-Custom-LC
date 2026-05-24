#!/usr/bin/env python3
"""
aCis Datapack XML Editor

Edits common datapack values safely with automatic backups:
  - Skill/buff effect time in data/xml/skills/*.xml
  - NPC drops in data/xml/npcs/*.xml

Run from aCis_datapack/tools:
  python datapack_editor.py

This tool edits XML text directly to preserve the original datapack formatting as much as possible.
"""

from __future__ import annotations

import datetime
import re
import shutil
from dataclasses import dataclass
from pathlib import Path
from typing import Optional

ROOT = Path(__file__).resolve().parents[1]
SKILLS_DIR = ROOT / "data" / "xml" / "skills"
NPCS_DIR = ROOT / "data" / "xml" / "npcs"
BACKUP_DIR = ROOT / "tools" / "datapack_editor_backups"
LOG_FILE = ROOT / "tools" / "datapack_editor_changes.log"


def now_stamp() -> str:
    return datetime.datetime.now().strftime("%Y%m%d_%H%M%S")


def backup_file(path: Path) -> Path:
    BACKUP_DIR.mkdir(parents=True, exist_ok=True)
    backup = BACKUP_DIR / f"{path.name}.{now_stamp()}.bak"
    shutil.copy2(path, backup)
    return backup


def log_change(message: str) -> None:
    with LOG_FILE.open("a", encoding="utf-8") as f:
        f.write(f"[{datetime.datetime.now().isoformat(timespec='seconds')}] {message}\n")


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def write_text(path: Path, text: str) -> None:
    path.write_text(text, encoding="utf-8")


@dataclass
class SkillMatch:
    file: Path
    skill_id: str
    name: str
    start: int
    end: int
    block: str


@dataclass
class NpcMatch:
    file: Path
    npc_id: str
    name: str
    start: int
    end: int
    block: str


def find_skill(skill_id: str) -> Optional[SkillMatch]:
    pattern = re.compile(rf'<skill\s+id="{re.escape(skill_id)}"[^>]*>.*?</skill>', re.DOTALL)
    name_pattern = re.compile(r'name="([^"]*)"')

    for path in sorted(SKILLS_DIR.glob("*.xml")):
        text = read_text(path)
        match = pattern.search(text)
        if match:
            header = match.group(0).split(">", 1)[0]
            name = name_pattern.search(header)
            return SkillMatch(path, skill_id, name.group(1) if name else "", match.start(), match.end(), match.group(0))
    return None


def list_skill_effect_times(skill_id: str) -> None:
    skill = find_skill(skill_id)
    if not skill:
        print(f"Skill {skill_id} not found under {SKILLS_DIR}")
        return

    print(f"\nSkill {skill.skill_id} - {skill.name}")
    print(f"File: {skill.file.relative_to(ROOT)}")
    found = False
    for i, match in enumerate(re.finditer(r'<effect\b[^>]*\btime="([^"]+)"[^>]*>', skill.block), start=1):
        found = True
        print(f"  Effect #{i}: time={match.group(1)}")
        print(f"    {match.group(0).strip()}")
    if not found:
        print("  No <effect ... time=\"...\"> entries found.")


def set_skill_effect_time(skill_id: str, new_time: str, effect_index: int = 1) -> None:
    skill = find_skill(skill_id)
    if not skill:
        print(f"Skill {skill_id} not found.")
        return

    effect_pattern = re.compile(r'(<effect\b[^>]*\btime=")([^"]+)("[^>]*>)')
    matches = list(effect_pattern.finditer(skill.block))
    if not matches:
        print(f"Skill {skill_id} has no editable effect time.")
        return
    if effect_index < 1 or effect_index > len(matches):
        print(f"Invalid effect index. This skill has {len(matches)} effect time entries.")
        return

    target = matches[effect_index - 1]
    old_time = target.group(2)
    new_block = skill.block[:target.start()] + target.group(1) + str(new_time) + target.group(3) + skill.block[target.end():]

    text = read_text(skill.file)
    new_text = text[:skill.start] + new_block + text[skill.end:]

    backup = backup_file(skill.file)
    write_text(skill.file, new_text)
    log_change(f"Skill {skill_id} ({skill.name}) effect #{effect_index} time {old_time} -> {new_time} in {skill.file}")
    print(f"Updated skill {skill_id} effect #{effect_index}: {old_time} -> {new_time}")
    print(f"Backup: {backup}")


def find_npc(npc_id: str) -> Optional[NpcMatch]:
    pattern = re.compile(rf'<npc\s+id="{re.escape(npc_id)}"[^>]*>.*?</npc>', re.DOTALL)
    name_pattern = re.compile(r'name="([^"]*)"')

    for path in sorted(NPCS_DIR.glob("*.xml")):
        text = read_text(path)
        match = pattern.search(text)
        if match:
            header = match.group(0).split(">", 1)[0]
            name = name_pattern.search(header)
            return NpcMatch(path, npc_id, name.group(1) if name else "", match.start(), match.end(), match.group(0))
    return None


def list_npc_drops(npc_id: str) -> None:
    npc = find_npc(npc_id)
    if not npc:
        print(f"NPC {npc_id} not found under {NPCS_DIR}")
        return

    print(f"\nNPC {npc.npc_id} - {npc.name}")
    print(f"File: {npc.file.relative_to(ROOT)}")
    if "<drops>" not in npc.block:
        print("  No drops block found.")
        return

    cat_type = "UNKNOWN"
    cat_chance = ""
    for line in npc.block.splitlines():
        cat = re.search(r'<category\s+type="([^"]+)"\s+chance="([^"]+)"', line)
        if cat:
            cat_type, cat_chance = cat.group(1), cat.group(2)
            continue
        drop = re.search(r'<drop\s+itemid="([^"]+)"\s+min="([^"]+)"\s+max="([^"]+)"\s+chance="([^"]+)"', line)
        if drop:
            print(f"  [{cat_type} {cat_chance}%] item={drop.group(1)} min={drop.group(2)} max={drop.group(3)} chance={drop.group(4)}")


def set_npc_drop(npc_id: str, item_id: str, min_count: str, max_count: str, chance: str) -> None:
    npc = find_npc(npc_id)
    if not npc:
        print(f"NPC {npc_id} not found.")
        return

    drop_pattern = re.compile(rf'(<drop\s+itemid="{re.escape(item_id)}"\s+min=")([^"]+)("\s+max=")([^"]+)("\s+chance=")([^"]+)("/>)')
    match = drop_pattern.search(npc.block)
    if not match:
        print(f"Drop item {item_id} not found on NPC {npc_id}. Use Add NPC drop instead.")
        return

    old = (match.group(2), match.group(4), match.group(6))
    replacement = f'{match.group(1)}{min_count}{match.group(3)}{max_count}{match.group(5)}{chance}{match.group(7)}'
    new_block = npc.block[:match.start()] + replacement + npc.block[match.end():]

    text = read_text(npc.file)
    new_text = text[:npc.start] + new_block + text[npc.end:]

    backup = backup_file(npc.file)
    write_text(npc.file, new_text)
    log_change(f"NPC {npc_id} ({npc.name}) drop {item_id} {old} -> ({min_count}, {max_count}, {chance}) in {npc.file}")
    print(f"Updated NPC {npc_id} drop item {item_id}.")
    print(f"Backup: {backup}")


def add_npc_drop(npc_id: str, item_id: str, min_count: str, max_count: str, chance: str, category_type: str = "DROP", category_chance: str = "100.0") -> None:
    npc = find_npc(npc_id)
    if not npc:
        print(f"NPC {npc_id} not found.")
        return

    drop_line = f'\t\t\t<category type="{category_type}" chance="{category_chance}">\n\t\t\t\t<drop itemid="{item_id}" min="{min_count}" max="{max_count}" chance="{chance}"/>\n\t\t\t</category>\n'

    if "<drops>" in npc.block:
        new_block = npc.block.replace("\t\t</drops>", drop_line + "\t\t</drops>", 1)
    else:
        insert_at = npc.block.find("\t\t<skills>")
        drops_block = f'\t\t<drops>\n{drop_line}\t\t</drops>\n'
        if insert_at >= 0:
            new_block = npc.block[:insert_at] + drops_block + npc.block[insert_at:]
        else:
            new_block = npc.block.replace("\t</npc>", drops_block + "\t</npc>", 1)

    text = read_text(npc.file)
    new_text = text[:npc.start] + new_block + text[npc.end:]

    backup = backup_file(npc.file)
    write_text(npc.file, new_text)
    log_change(f"NPC {npc_id} ({npc.name}) added drop item {item_id} min={min_count} max={max_count} chance={chance} category={category_type}/{category_chance} in {npc.file}")
    print(f"Added drop item {item_id} to NPC {npc_id}.")
    print(f"Backup: {backup}")


def prompt(text: str, default: Optional[str] = None) -> str:
    value = input(f"{text}{f' [{default}]' if default else ''}: ").strip()
    return value if value else (default or "")


def main() -> None:
    print("aCis Datapack XML Editor")
    print(f"Datapack root: {ROOT}")

    while True:
        print("\nChoose action:")
        print("  1) List skill effect times")
        print("  2) Set skill effect time")
        print("  3) List NPC drops")
        print("  4) Edit existing NPC drop")
        print("  5) Add NPC drop")
        print("  q) Quit")
        choice = input("> ").strip().lower()

        if choice == "1":
            list_skill_effect_times(prompt("Skill ID"))
        elif choice == "2":
            skill_id = prompt("Skill ID")
            list_skill_effect_times(skill_id)
            idx = int(prompt("Effect index", "1"))
            new_time = prompt("New time in seconds, or table name like #ench1time")
            set_skill_effect_time(skill_id, new_time, idx)
        elif choice == "3":
            list_npc_drops(prompt("NPC ID"))
        elif choice == "4":
            npc_id = prompt("NPC ID")
            list_npc_drops(npc_id)
            item_id = prompt("Item ID")
            min_count = prompt("New min")
            max_count = prompt("New max")
            chance = prompt("New chance")
            set_npc_drop(npc_id, item_id, min_count, max_count, chance)
        elif choice == "5":
            npc_id = prompt("NPC ID")
            item_id = prompt("Item ID")
            min_count = prompt("Min", "1")
            max_count = prompt("Max", "1")
            chance = prompt("Drop chance", "100.0")
            category_type = prompt("Category type", "DROP")
            category_chance = prompt("Category chance", "100.0")
            add_npc_drop(npc_id, item_id, min_count, max_count, chance, category_type, category_chance)
        elif choice == "q":
            break
        else:
            print("Unknown option.")


if __name__ == "__main__":
    main()
