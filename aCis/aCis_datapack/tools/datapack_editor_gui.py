#!/usr/bin/env python3
"""
aCis Datapack GUI Editor

Run from aCis_datapack/tools:
  python datapack_editor_gui.py

Features:
  - Open one skills XML and edit many <effect time="..."> values before saving once.
  - Open one NPC XML and edit many <drop ...> values before saving once.
  - Add a boss/custom drop template to selected boss NPCs.
  - Creates one backup per saved file and writes a change log.
"""

from __future__ import annotations

import datetime
import re
import shutil
import tkinter as tk
from dataclasses import dataclass
from pathlib import Path
from tkinter import filedialog, messagebox, ttk

ROOT = Path(__file__).resolve().parents[1]
SKILLS_DIR = ROOT / "data" / "xml" / "skills"
NPCS_DIR = ROOT / "data" / "xml" / "npcs"
BACKUP_DIR = ROOT / "tools" / "datapack_editor_backups"
LOG_FILE = ROOT / "tools" / "datapack_editor_changes.log"


def stamp() -> str:
    return datetime.datetime.now().strftime("%Y%m%d_%H%M%S")


def backup(path: Path) -> Path:
    BACKUP_DIR.mkdir(parents=True, exist_ok=True)
    target = BACKUP_DIR / f"{path.name}.{stamp()}.bak"
    shutil.copy2(path, target)
    return target


def log(msg: str) -> None:
    with LOG_FILE.open("a", encoding="utf-8") as f:
        f.write(f"[{datetime.datetime.now().isoformat(timespec='seconds')}] {msg}\n")


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def write(path: Path, text: str) -> None:
    path.write_text(text, encoding="utf-8")


@dataclass
class SkillRow:
    key: str
    skill_id: str
    name: str
    effect_no: int
    old_time: str
    new_time: str
    start: int
    end: int
    line: str


@dataclass
class DropRow:
    key: str
    npc_id: str
    npc_name: str
    npc_type: str
    cat_type: str
    cat_chance: str
    item_id: str
    old_min: str
    old_max: str
    old_chance: str
    new_min: str
    new_max: str
    new_chance: str
    start: int
    end: int
    line: str


@dataclass
class NpcBlock:
    key: str
    npc_id: str
    name: str
    npc_type: str
    start: int
    end: int
    block: str


class Editor(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("aCis Datapack GUI Editor")
        self.geometry("1240x760")
        self.skill_file: Path | None = None
        self.skill_text = ""
        self.skill_rows: list[SkillRow] = []
        self.npc_file: Path | None = None
        self.npc_text = ""
        self.drop_rows: list[DropRow] = []
        self.npcs: list[NpcBlock] = []
        self._ui()

    def _ui(self):
        nb = ttk.Notebook(self)
        nb.pack(fill="both", expand=True, padx=8, pady=8)
        self.skill_tab = ttk.Frame(nb)
        self.drop_tab = ttk.Frame(nb)
        self.help_tab = ttk.Frame(nb)
        nb.add(self.skill_tab, text="Buff / Skill Times")
        nb.add(self.drop_tab, text="NPC Drops / Boss Drops")
        nb.add(self.help_tab, text="Help")
        self._skill_ui()
        self._drop_ui()
        self._help_ui()

    def _skill_ui(self):
        top = ttk.Frame(self.skill_tab)
        top.pack(fill="x", padx=8, pady=8)
        ttk.Button(top, text="Open skills XML", command=self.open_skills).pack(side="left")
        self.skill_label = ttk.Label(top, text="No file loaded")
        self.skill_label.pack(side="left", padx=8)
        ttk.Label(top, text="Filter").pack(side="left", padx=(16, 4))
        self.skill_filter = tk.StringVar()
        self.skill_filter.trace_add("write", lambda *_: self.refresh_skills())
        ttk.Entry(top, textvariable=self.skill_filter, width=28).pack(side="left")
        ttk.Label(top, text="New time").pack(side="left", padx=(16, 4))
        self.skill_time = tk.StringVar(value="3600")
        ttk.Entry(top, textvariable=self.skill_time, width=10).pack(side="left")
        ttk.Button(top, text="Apply selected", command=self.apply_skill_selected).pack(side="left", padx=4)
        ttk.Button(top, text="Apply visible", command=self.apply_skill_visible).pack(side="left", padx=4)
        ttk.Button(top, text="Save once", command=self.save_skills).pack(side="right")

        cols = ("id", "name", "effect", "old", "new", "line")
        self.skill_tree = ttk.Treeview(self.skill_tab, columns=cols, show="headings", selectmode="extended")
        for col, title, width in [("id", "Skill ID", 80), ("name", "Name", 240), ("effect", "Effect #", 70), ("old", "Old", 80), ("new", "New", 80), ("line", "Effect line", 650)]:
            self.skill_tree.heading(col, text=title)
            self.skill_tree.column(col, width=width, stretch=(col == "line"))
        self.skill_tree.pack(fill="both", expand=True, padx=8, pady=4)
        self.skill_tree.bind("<Double-1>", self.edit_skill_popup)
        ttk.Label(self.skill_tab, text="Tip: load one skill XML, filter skills, select 10 buffs, Apply selected, then Save once.").pack(fill="x", padx=8, pady=4)

    def _drop_ui(self):
        top = ttk.Frame(self.drop_tab)
        top.pack(fill="x", padx=8, pady=8)
        ttk.Button(top, text="Open NPC XML", command=self.open_npcs).pack(side="left")
        self.npc_label = ttk.Label(top, text="No file loaded")
        self.npc_label.pack(side="left", padx=8)
        ttk.Label(top, text="Filter").pack(side="left", padx=(16, 4))
        self.drop_filter = tk.StringVar()
        self.drop_filter.trace_add("write", lambda *_: self.refresh_drops())
        ttk.Entry(top, textvariable=self.drop_filter, width=28).pack(side="left")
        ttk.Button(top, text="Edit selected drop", command=self.edit_drop_popup).pack(side="left", padx=4)
        ttk.Button(top, text="Add boss template to selected NPCs", command=self.add_boss_template_popup).pack(side="left", padx=4)
        ttk.Button(top, text="Save once", command=self.save_npcs).pack(side="right")

        cols = ("npc", "name", "type", "cat", "item", "old", "new", "line")
        self.drop_tree = ttk.Treeview(self.drop_tab, columns=cols, show="headings", selectmode="extended")
        for col, title, width in [("npc", "NPC", 75), ("name", "Name", 200), ("type", "Type", 85), ("cat", "Category", 120), ("item", "Item", 70), ("old", "Old min/max/chance", 140), ("new", "New min/max/chance", 150), ("line", "Drop line", 480)]:
            self.drop_tree.heading(col, text=title)
            self.drop_tree.column(col, width=width, stretch=(col == "line"))
        self.drop_tree.pack(fill="both", expand=True, padx=8, pady=4)
        self.drop_tree.bind("<Double-1>", lambda _e: self.edit_drop_popup())
        ttk.Label(self.drop_tab, text="Tip: filter by NPC, item, Boss/GrandBoss, or DROP. Boss template adds one configured drop category to each selected boss NPC.").pack(fill="x", padx=8, pady=4)

    def _help_ui(self):
        text = tk.Text(self.help_tab, wrap="word")
        text.pack(fill="both", expand=True, padx=8, pady=8)
        text.insert("1.0", """
aCis Datapack GUI Editor

Buff times:
1. Open a file from data/xml/skills, for example 1000-1099.xml.
2. Filter by skill id, name, or time.
3. Select multiple rows.
4. Enter new time, for example 3600.
5. Click Apply selected or Apply visible.
6. Click Save once.

NPC drops:
1. Open a file from data/xml/npcs, for example 29000-29999.xml.
2. Filter by NPC id, NPC name, item id, Boss, GrandBoss, DROP, CURRENCY.
3. Double-click a drop to edit min/max/chance.
4. Or select boss NPC/drop rows and add a boss template.
5. Click Save once.

Safety:
- Each save creates one backup in tools/datapack_editor_backups.
- Each save writes to tools/datapack_editor_changes.log.
- The tool edits only the loaded XML file.
- Restart server after editing datapack XML.
""")
        text.configure(state="disabled")

    # ---------- skills ----------
    def open_skills(self):
        path = filedialog.askopenfilename(initialdir=str(SKILLS_DIR), filetypes=[("XML", "*.xml"), ("All", "*.*")])
        if not path:
            return
        self.skill_file = Path(path)
        self.skill_text = read(self.skill_file)
        self.skill_label.config(text=str(self._rel(self.skill_file)))
        self.parse_skills()
        self.refresh_skills()

    def parse_skills(self):
        self.skill_rows.clear()
        skill_re = re.compile(r'<skill\s+id="([^"]+)"[^>]*name="([^"]*)"[^>]*>.*?</skill>', re.DOTALL)
        effect_re = re.compile(r'<effect\b[^>]*\btime="([^"]+)"[^>]*>')
        for sm in skill_re.finditer(self.skill_text):
            block = sm.group(0)
            no = 0
            for em in effect_re.finditer(block):
                no += 1
                start, end = sm.start() + em.start(), sm.start() + em.end()
                key = f"skill:{sm.group(1)}:{no}:{start}"
                self.skill_rows.append(SkillRow(key, sm.group(1), sm.group(2), no, em.group(1), em.group(1), start, end, em.group(0).strip()))

    def refresh_skills(self):
        self.skill_tree.delete(*self.skill_tree.get_children())
        f = self.skill_filter.get().lower().strip()
        for r in self.skill_rows:
            hay = f"{r.skill_id} {r.name} {r.old_time} {r.new_time} {r.line}".lower()
            if f and f not in hay:
                continue
            self.skill_tree.insert("", "end", iid=r.key, values=(r.skill_id, r.name, r.effect_no, r.old_time, r.new_time, r.line))

    def skill_by_key(self, key: str) -> SkillRow | None:
        return next((r for r in self.skill_rows if r.key == key), None)

    def apply_skill_selected(self):
        value = self.skill_time.get().strip()
        if not value:
            return
        for key in self.skill_tree.selection():
            row = self.skill_by_key(key)
            if row:
                row.new_time = value
        self.refresh_skills()

    def apply_skill_visible(self):
        value = self.skill_time.get().strip()
        if not value:
            return
        for key in self.skill_tree.get_children():
            row = self.skill_by_key(key)
            if row:
                row.new_time = value
        self.refresh_skills()

    def edit_skill_popup(self, _event=None):
        sel = self.skill_tree.selection()
        if not sel:
            return
        row = self.skill_by_key(sel[0])
        if not row:
            return
        self._value_popup("Edit skill time", f"{row.skill_id} {row.name} effect #{row.effect_no}", row.new_time, lambda v: self._set_skill(row, v))

    def _set_skill(self, row: SkillRow, value: str):
        row.new_time = value.strip()
        self.refresh_skills()

    def save_skills(self):
        if not self.skill_file:
            return
        changed = [r for r in self.skill_rows if r.new_time != r.old_time]
        if not changed:
            messagebox.showinfo("No changes", "No skill time changes to save.")
            return
        text = self.skill_text
        for r in sorted(changed, key=lambda x: x.start, reverse=True):
            old_line = text[r.start:r.end]
            new_line = re.sub(r'time="[^"]+"', f'time="{r.new_time}"', old_line, count=1)
            text = text[:r.start] + new_line + text[r.end:]
        b = backup(self.skill_file)
        write(self.skill_file, text)
        for r in changed:
            log(f"Skill {r.skill_id} {r.name} effect {r.effect_no}: {r.old_time} -> {r.new_time} in {self.skill_file}")
        self.skill_text = text
        self.parse_skills()
        self.refresh_skills()
        messagebox.showinfo("Saved", f"Saved {len(changed)} skill changes.\nBackup: {b}")

    # ---------- drops ----------
    def open_npcs(self):
        path = filedialog.askopenfilename(initialdir=str(NPCS_DIR), filetypes=[("XML", "*.xml"), ("All", "*.*")])
        if not path:
            return
        self.npc_file = Path(path)
        self.npc_text = read(self.npc_file)
        self.npc_label.config(text=str(self._rel(self.npc_file)))
        self.parse_npcs()
        self.refresh_drops()

    def parse_npcs(self):
        self.drop_rows.clear()
        self.npcs.clear()
        npc_re = re.compile(r'<npc\s+id="([^"]+)"[^>]*name="([^"]*)"[^>]*>.*?</npc>', re.DOTALL)
        cat_re = re.compile(r'<category\s+type="([^"]+)"\s+chance="([^"]+)"[^>]*>(.*?)</category>', re.DOTALL)
        drop_re = re.compile(r'<drop\s+itemid="([^"]+)"\s+min="([^"]+)"\s+max="([^"]+)"\s+chance="([^"]+)"\s*/>')
        type_re = re.compile(r'<set\s+name="type"\s+val="([^"]+)"\s*/>')
        for nm in npc_re.finditer(self.npc_text):
            block = nm.group(0)
            npc_type = type_re.search(block).group(1) if type_re.search(block) else ""
            npc = NpcBlock(f"npc:{nm.group(1)}:{nm.start()}", nm.group(1), nm.group(2), npc_type, nm.start(), nm.end(), block)
            self.npcs.append(npc)
            for cm in cat_re.finditer(block):
                cat_block = cm.group(3)
                for dm in drop_re.finditer(cat_block):
                    start = nm.start() + cm.start(3) + dm.start()
                    end = nm.start() + cm.start(3) + dm.end()
                    key = f"drop:{npc.npc_id}:{dm.group(1)}:{start}"
                    self.drop_rows.append(DropRow(key, npc.npc_id, npc.name, npc.npc_type, cm.group(1), cm.group(2), dm.group(1), dm.group(2), dm.group(3), dm.group(4), dm.group(2), dm.group(3), dm.group(4), start, end, dm.group(0).strip()))

    def refresh_drops(self):
        self.drop_tree.delete(*self.drop_tree.get_children())
        f = self.drop_filter.get().lower().strip()
        for r in self.drop_rows:
            hay = f"{r.npc_id} {r.npc_name} {r.npc_type} {r.cat_type} {r.item_id} {r.old_min} {r.old_max} {r.old_chance} {r.new_min} {r.new_max} {r.new_chance}".lower()
            if f and f not in hay:
                continue
            self.drop_tree.insert("", "end", iid=r.key, values=(r.npc_id, r.npc_name, r.npc_type, f"{r.cat_type}/{r.cat_chance}", r.item_id, f"{r.old_min}/{r.old_max}/{r.old_chance}", f"{r.new_min}/{r.new_max}/{r.new_chance}", r.line))

    def drop_by_key(self, key: str) -> DropRow | None:
        return next((r for r in self.drop_rows if r.key == key), None)

    def edit_drop_popup(self):
        sel = self.drop_tree.selection()
        if not sel:
            return
        row = self.drop_by_key(sel[0])
        if not row:
            return
        win = tk.Toplevel(self)
        win.title(f"Edit drop {row.item_id}")
        vals = []
        for label, initial in [("Min", row.new_min), ("Max", row.new_max), ("Chance", row.new_chance)]:
            ttk.Label(win, text=label).pack(anchor="w", padx=8, pady=(8, 0))
            var = tk.StringVar(value=initial)
            ttk.Entry(win, textvariable=var, width=24).pack(padx=8, pady=2)
            vals.append(var)
        def ok():
            row.new_min, row.new_max, row.new_chance = [v.get().strip() for v in vals]
            self.refresh_drops()
            win.destroy()
        ttk.Button(win, text="Apply", command=ok).pack(pady=8)
        win.transient(self)
        win.grab_set()

    def add_boss_template_popup(self):
        if not self.npc_file:
            return
        selected_npcs = self._selected_npc_ids()
        if not selected_npcs:
            messagebox.showwarning("Select NPCs", "Select at least one row belonging to the boss NPCs you want to modify.")
            return
        win = tk.Toplevel(self)
        win.title("Add boss drop template")
        fields = []
        defaults = [("Item ID", "57"), ("Min", "1"), ("Max", "1"), ("Drop chance", "100.0"), ("Category type", "DROP"), ("Category chance", "100.0")]
        for label, initial in defaults:
            ttk.Label(win, text=label).pack(anchor="w", padx=8, pady=(8, 0))
            var = tk.StringVar(value=initial)
            ttk.Entry(win, textvariable=var, width=28).pack(padx=8, pady=2)
            fields.append(var)
        def ok():
            item, mn, mx, ch, ct, cc = [v.get().strip() for v in fields]
            self._add_drop_template_to_npcs(selected_npcs, item, mn, mx, ch, ct, cc)
            win.destroy()
        ttk.Button(win, text=f"Add to {len(selected_npcs)} NPC(s)", command=ok).pack(pady=8)
        win.transient(self)
        win.grab_set()

    def _selected_npc_ids(self) -> set[str]:
        out = set()
        for key in self.drop_tree.selection():
            row = self.drop_by_key(key)
            if row:
                out.add(row.npc_id)
        return out

    def _add_drop_template_to_npcs(self, npc_ids: set[str], item: str, mn: str, mx: str, ch: str, ct: str, cc: str):
        if not self.npc_file:
            return
        text = self.npc_text
        changed_count = 0
        for npc in sorted([n for n in self.npcs if n.npc_id in npc_ids], key=lambda n: n.start, reverse=True):
            block = text[npc.start:npc.end]
            drop = f'\t\t\t<category type="{ct}" chance="{cc}">\n\t\t\t\t<drop itemid="{item}" min="{mn}" max="{mx}" chance="{ch}"/>\n\t\t\t</category>\n'
            if "\t\t</drops>" in block:
                block = block.replace("\t\t</drops>", drop + "\t\t</drops>", 1)
            elif "\t\t<skills>" in block:
                block = block.replace("\t\t<skills>", f"\t\t<drops>\n{drop}\t\t</drops>\n\t\t<skills>", 1)
            else:
                block = block.replace("\t</npc>", f"\t\t<drops>\n{drop}\t\t</drops>\n\t</npc>", 1)
            text = text[:npc.start] + block + text[npc.end:]
            changed_count += 1
            log(f"NPC {npc.npc_id} {npc.name}: added template drop item={item} min={mn} max={mx} chance={ch} category={ct}/{cc}")
        self.npc_text = text
        self.parse_npcs()
        self.refresh_drops()
        messagebox.showinfo("Staged", f"Staged template drop for {changed_count} NPC(s). Click Save once to write file.")

    def save_npcs(self):
        if not self.npc_file:
            return
        changed = [r for r in self.drop_rows if (r.new_min, r.new_max, r.new_chance) != (r.old_min, r.old_max, r.old_chance)]
        text = self.npc_text
        for r in sorted(changed, key=lambda x: x.start, reverse=True):
            old_line = text[r.start:r.end]
            new_line = re.sub(r'min="[^"]+"', f'min="{r.new_min}"', old_line, count=1)
            new_line = re.sub(r'max="[^"]+"', f'max="{r.new_max}"', new_line, count=1)
            new_line = re.sub(r'chance="[^"]+"', f'chance="{r.new_chance}"', new_line, count=1)
            text = text[:r.start] + new_line + text[r.end:]
        if not changed and text == read(self.npc_file):
            messagebox.showinfo("No changes", "No NPC drop changes to save.")
            return
        b = backup(self.npc_file)
        write(self.npc_file, text)
        for r in changed:
            log(f"NPC {r.npc_id} {r.npc_name} drop {r.item_id}: {r.old_min}/{r.old_max}/{r.old_chance} -> {r.new_min}/{r.new_max}/{r.new_chance}")
        self.npc_text = text
        self.parse_npcs()
        self.refresh_drops()
        messagebox.showinfo("Saved", f"Saved NPC XML. Edited drops: {len(changed)}\nBackup: {b}")

    # ---------- common ----------
    def _value_popup(self, title: str, label: str, initial: str, callback):
        win = tk.Toplevel(self)
        win.title(title)
        ttk.Label(win, text=label).pack(anchor="w", padx=8, pady=(8, 0))
        var = tk.StringVar(value=initial)
        ent = ttk.Entry(win, textvariable=var, width=30)
        ent.pack(padx=8, pady=4)
        def ok():
            callback(var.get())
            win.destroy()
        ttk.Button(win, text="Apply", command=ok).pack(pady=8)
        ent.focus()
        win.transient(self)
        win.grab_set()

    def _rel(self, p: Path):
        try:
            return p.relative_to(ROOT)
        except ValueError:
            return p


if __name__ == "__main__":
    Editor().mainloop()
