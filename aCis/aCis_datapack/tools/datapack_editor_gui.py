#!/usr/bin/env python3
"""
aCis Datapack GUI Editor — v2

Run from aCis_datapack/tools:
  python datapack_editor_gui.py

To build a standalone .exe on Windows:
  pip install pyinstaller
  run build_exe.bat

Features:
  - Skill tab : open any skills XML, filter by name/id/type, bulk-set time for many
    effects at once, save once.
  - Drop tab  : open any NPC XML, select multiple drops, bulk-edit min/max/chance in
    one popup for all selected rows, save once.
  - Boss template : add a configured drop category to several boss NPCs at once.
  - Pending changes highlighted in yellow; saves create a backup and write a change log.
  - Ctrl+S saves the active tab's file.  Ctrl+A selects all visible rows.
"""

from __future__ import annotations

import datetime
import re
import shutil
import tkinter as tk
from dataclasses import dataclass
from pathlib import Path
from tkinter import filedialog, messagebox, ttk
from typing import Callable, Optional

ROOT = Path(__file__).resolve().parents[1]
SKILLS_DIR = ROOT / "data" / "xml" / "skills"
NPCS_DIR = ROOT / "data" / "xml" / "npcs"
BACKUP_DIR = ROOT / "tools" / "datapack_editor_backups"
LOG_FILE = ROOT / "tools" / "datapack_editor_changes.log"

CHANGED_BG = "#fff9c4"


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


def read_file(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def write_file(path: Path, text: str) -> None:
    path.write_text(text, encoding="utf-8")


@dataclass
class SkillRow:
    key: str
    skill_id: str
    name: str
    skill_type: str
    effect_no: int
    old_time: str
    new_time: str
    start: int
    end: int
    line: str

    @property
    def changed(self) -> bool:
        return self.new_time != self.old_time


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

    @property
    def changed(self) -> bool:
        return (self.new_min, self.new_max, self.new_chance) != (self.old_min, self.old_max, self.old_chance)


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
    def __init__(self) -> None:
        super().__init__()
        self.title("aCis Datapack Editor")
        self.geometry("1340x820")
        self.minsize(900, 600)

        self.skill_file: Optional[Path] = None
        self.skill_text: str = ""
        self.skill_rows: list[SkillRow] = []

        self.npc_file: Optional[Path] = None
        self.npc_text: str = ""
        self.drop_rows: list[DropRow] = []
        self.npcs: list[NpcBlock] = []

        self._build_ui()
        self.bind("<Control-s>", self._ctrl_s)
        self.bind("<Control-a>", self._ctrl_a)

    # ── Main layout ────────────────────────────────────────────────────────────

    def _build_ui(self) -> None:
        self.notebook = ttk.Notebook(self)
        self.notebook.pack(fill="both", expand=True, padx=8, pady=(8, 0))

        self.skill_tab = ttk.Frame(self.notebook)
        self.drop_tab = ttk.Frame(self.notebook)
        self.help_tab = ttk.Frame(self.notebook)

        self.notebook.add(self.skill_tab, text="  Buff / Skill Times  ")
        self.notebook.add(self.drop_tab, text="  NPC Drops / Boss Drops  ")
        self.notebook.add(self.help_tab, text="  Help  ")

        self._build_skill_ui()
        self._build_drop_ui()
        self._build_help_ui()

        self.status_var = tk.StringVar(value="Ready — open a skills or NPC XML file to begin.")
        ttk.Label(self, textvariable=self.status_var, relief="sunken", anchor="w",
                  padding=(6, 2)).pack(fill="x", side="bottom", padx=8, pady=(2, 4))

    # ── Skill tab ──────────────────────────────────────────────────────────────

    def _build_skill_ui(self) -> None:
        top = ttk.Frame(self.skill_tab)
        top.pack(fill="x", padx=8, pady=6)

        ttk.Button(top, text="Open skills XML…", command=self.open_skills).pack(side="left")
        self.skill_label = ttk.Label(top, text="No file loaded", foreground="gray")
        self.skill_label.pack(side="left", padx=8)

        ttk.Separator(top, orient="vertical").pack(side="left", fill="y", padx=8)

        ttk.Label(top, text="Filter:").pack(side="left")
        self.skill_filter = tk.StringVar()
        self.skill_filter.trace_add("write", lambda *_: self.refresh_skills())
        ttk.Entry(top, textvariable=self.skill_filter, width=20).pack(side="left", padx=4)

        self.buff_only = tk.BooleanVar(value=False)
        ttk.Checkbutton(top, text="BUFF only", variable=self.buff_only,
                        command=self.refresh_skills).pack(side="left", padx=4)

        ttk.Separator(top, orient="vertical").pack(side="left", fill="y", padx=8)

        ttk.Label(top, text="New time (sec):").pack(side="left")
        self.skill_time = tk.StringVar(value="3600")
        ttk.Entry(top, textvariable=self.skill_time, width=8).pack(side="left", padx=4)

        ttk.Button(top, text="Apply to selected", command=self.apply_skill_selected).pack(side="left", padx=2)
        ttk.Button(top, text="Apply to all visible", command=self.apply_skill_visible).pack(side="left", padx=2)
        ttk.Button(top, text="Reset selected", command=self.reset_skill_selected).pack(side="left", padx=2)

        ttk.Button(top, text="Save  (Ctrl+S)", command=self.save_skills).pack(side="right")
        ttk.Button(top, text="Select all  (Ctrl+A)", command=self.select_all_skills).pack(side="right", padx=4)

        cols = ("id", "type", "name", "effect", "old", "new", "line")
        self.skill_tree = ttk.Treeview(
            self.skill_tab, columns=cols, show="headings", selectmode="extended"
        )
        for col, title, width, stretch in [
            ("id",     "Skill ID",    80,  False),
            ("type",   "Type",        95,  False),
            ("name",   "Name",       230,  False),
            ("effect", "Effect #",    65,  False),
            ("old",    "Old time",    85,  False),
            ("new",    "New time",    85,  False),
            ("line",   "Effect tag", 580,  True),
        ]:
            self.skill_tree.heading(col, text=title,
                                    command=lambda c=col: self._sort_tree(self.skill_tree, c))
            self.skill_tree.column(col, width=width, stretch=stretch)

        self.skill_tree.tag_configure("changed", background=CHANGED_BG)

        vsb = ttk.Scrollbar(self.skill_tab, orient="vertical", command=self.skill_tree.yview)
        self.skill_tree.configure(yscrollcommand=vsb.set)
        vsb.pack(side="right", fill="y", padx=(0, 8))
        self.skill_tree.pack(fill="both", expand=True, padx=(8, 0), pady=4)
        self.skill_tree.bind("<Double-1>", self._edit_skill_popup)

        self.skill_status = ttk.Label(self.skill_tab, text="", anchor="w", foreground="#555")
        self.skill_status.pack(fill="x", padx=8, pady=(0, 4))

    # ── Drop tab ───────────────────────────────────────────────────────────────

    def _build_drop_ui(self) -> None:
        top = ttk.Frame(self.drop_tab)
        top.pack(fill="x", padx=8, pady=6)

        ttk.Button(top, text="Open NPC XML…", command=self.open_npcs).pack(side="left")
        self.npc_label = ttk.Label(top, text="No file loaded", foreground="gray")
        self.npc_label.pack(side="left", padx=8)

        ttk.Separator(top, orient="vertical").pack(side="left", fill="y", padx=8)

        ttk.Label(top, text="Filter:").pack(side="left")
        self.drop_filter = tk.StringVar()
        self.drop_filter.trace_add("write", lambda *_: self.refresh_drops())
        ttk.Entry(top, textvariable=self.drop_filter, width=20).pack(side="left", padx=4)

        for label in ("Monster", "Boss", "GrandBoss"):
            ttk.Button(top, text=label, width=10,
                       command=lambda t=label: self.drop_filter.set(t)).pack(side="left", padx=2)
        ttk.Button(top, text="Clear",
                   command=lambda: self.drop_filter.set("")).pack(side="left", padx=2)

        ttk.Separator(top, orient="vertical").pack(side="left", fill="y", padx=8)

        ttk.Button(top, text="Edit selected drop(s)…", command=self.edit_drop_popup).pack(side="left", padx=2)
        ttk.Button(top, text="Reset selected", command=self.reset_drop_selected).pack(side="left", padx=2)
        ttk.Button(top, text="Add boss template…", command=self.add_boss_template_popup).pack(side="left", padx=2)

        ttk.Button(top, text="Save  (Ctrl+S)", command=self.save_npcs).pack(side="right")
        ttk.Button(top, text="Select all  (Ctrl+A)", command=self.select_all_drops).pack(side="right", padx=4)

        cols = ("npc", "name", "type", "cat", "item", "old", "new", "line")
        self.drop_tree = ttk.Treeview(
            self.drop_tab, columns=cols, show="headings", selectmode="extended"
        )
        for col, title, width, stretch in [
            ("npc",  "NPC ID",           75,  False),
            ("name", "NPC Name",        200,  False),
            ("type", "Type",             88,  False),
            ("cat",  "Category/Chance", 135,  False),
            ("item", "Item ID",          70,  False),
            ("old",  "Old min/max/ch",  148,  False),
            ("new",  "New min/max/ch",  155,  False),
            ("line", "Drop tag",        460,  True),
        ]:
            self.drop_tree.heading(col, text=title,
                                   command=lambda c=col: self._sort_tree(self.drop_tree, c))
            self.drop_tree.column(col, width=width, stretch=stretch)

        self.drop_tree.tag_configure("changed", background=CHANGED_BG)

        vsb2 = ttk.Scrollbar(self.drop_tab, orient="vertical", command=self.drop_tree.yview)
        self.drop_tree.configure(yscrollcommand=vsb2.set)
        vsb2.pack(side="right", fill="y", padx=(0, 8))
        self.drop_tree.pack(fill="both", expand=True, padx=(8, 0), pady=4)
        self.drop_tree.bind("<Double-1>", lambda _: self.edit_drop_popup())

        self.drop_status = ttk.Label(self.drop_tab, text="", anchor="w", foreground="#555")
        self.drop_status.pack(fill="x", padx=8, pady=(0, 4))

    # ── Help tab ───────────────────────────────────────────────────────────────

    def _build_help_ui(self) -> None:
        text = tk.Text(self.help_tab, wrap="word", font=("Courier New", 10), padx=8, pady=8)
        vsb = ttk.Scrollbar(self.help_tab, orient="vertical", command=text.yview)
        text.configure(yscrollcommand=vsb.set)
        vsb.pack(side="right", fill="y")
        text.pack(fill="both", expand=True, padx=8, pady=8)
        text.insert("1.0", _HELP_TEXT)
        text.configure(state="disabled")

    # ── Keyboard shortcuts ─────────────────────────────────────────────────────

    def _ctrl_s(self, _event: Optional[tk.Event] = None) -> None:
        tab = self.notebook.index(self.notebook.select())
        if tab == 0:
            self.save_skills()
        elif tab == 1:
            self.save_npcs()

    def _ctrl_a(self, _event: Optional[tk.Event] = None) -> None:
        tab = self.notebook.index(self.notebook.select())
        if tab == 0:
            self.select_all_skills()
        elif tab == 1:
            self.select_all_drops()

    # ── Skills — open / parse / display ───────────────────────────────────────

    def open_skills(self) -> None:
        path = filedialog.askopenfilename(
            initialdir=str(SKILLS_DIR),
            filetypes=[("XML files", "*.xml"), ("All files", "*.*")],
        )
        if not path:
            return
        self.skill_file = Path(path)
        self.skill_text = read_file(self.skill_file)
        self.skill_label.config(text=self._rel(self.skill_file), foreground="black")
        self.title(f"aCis Datapack Editor — {self.skill_file.name}")
        self._parse_skills()
        self.refresh_skills()
        self.status_var.set(f"Loaded {self.skill_file.name}  ({len(self.skill_rows)} effects found)")

    def _parse_skills(self) -> None:
        self.skill_rows.clear()
        skill_re = re.compile(
            r'<skill\s+id="([^"]+)"[^>]*name="([^"]*)"[^>]*>.*?</skill>', re.DOTALL
        )
        type_re = re.compile(r'<set\s+name="skillType"\s+val="([^"]+)"\s*/>')
        effect_re = re.compile(r'<effect\b[^>]*\btime="([^"]+)"[^>]*>')

        for sm in skill_re.finditer(self.skill_text):
            block = sm.group(0)
            tm = type_re.search(block)
            skill_type = tm.group(1) if tm else ""
            no = 0
            for em in effect_re.finditer(block):
                no += 1
                start = sm.start() + em.start()
                end = sm.start() + em.end()
                key = f"skill:{sm.group(1)}:{no}:{start}"
                self.skill_rows.append(
                    SkillRow(
                        key=key,
                        skill_id=sm.group(1),
                        name=sm.group(2),
                        skill_type=skill_type,
                        effect_no=no,
                        old_time=em.group(1),
                        new_time=em.group(1),
                        start=start,
                        end=end,
                        line=em.group(0).strip(),
                    )
                )

    def refresh_skills(self) -> None:
        self.skill_tree.delete(*self.skill_tree.get_children())
        f = self.skill_filter.get().lower().strip()
        buff_only = self.buff_only.get()
        shown = 0
        for r in self.skill_rows:
            if buff_only and "BUFF" not in r.skill_type.upper():
                continue
            hay = f"{r.skill_id} {r.name} {r.skill_type} {r.old_time} {r.new_time}".lower()
            if f and f not in hay:
                continue
            tags: tuple[str, ...] = ("changed",) if r.changed else ()
            self.skill_tree.insert(
                "", "end", iid=r.key,
                values=(r.skill_id, r.skill_type, r.name, r.effect_no,
                        r.old_time, r.new_time, r.line),
                tags=tags,
            )
            shown += 1
        total_changed = sum(1 for r in self.skill_rows if r.changed)
        self.skill_status.config(
            text=f"Showing {shown} of {len(self.skill_rows)} effects   "
                 f"|   {total_changed} pending change(s)"
        )

    def _skill_by_key(self, key: str) -> Optional[SkillRow]:
        return next((r for r in self.skill_rows if r.key == key), None)

    # ── Skills — editing actions ───────────────────────────────────────────────

    def apply_skill_selected(self) -> None:
        value = self.skill_time.get().strip()
        if not _validate_number(value, "New time"):
            return
        count = 0
        for key in self.skill_tree.selection():
            row = self._skill_by_key(key)
            if row:
                row.new_time = value
                count += 1
        self.refresh_skills()
        self.status_var.set(f"Applied new time={value} to {count} effect(s).  Click Save to write.")

    def apply_skill_visible(self) -> None:
        value = self.skill_time.get().strip()
        if not _validate_number(value, "New time"):
            return
        count = 0
        for key in self.skill_tree.get_children():
            row = self._skill_by_key(key)
            if row:
                row.new_time = value
                count += 1
        self.refresh_skills()
        self.status_var.set(f"Applied new time={value} to {count} visible effect(s).  Click Save to write.")

    def reset_skill_selected(self) -> None:
        for key in self.skill_tree.selection():
            row = self._skill_by_key(key)
            if row:
                row.new_time = row.old_time
        self.refresh_skills()

    def select_all_skills(self) -> None:
        self.skill_tree.selection_set(self.skill_tree.get_children())

    def _edit_skill_popup(self, _event: Optional[tk.Event] = None) -> None:
        sel = self.skill_tree.selection()
        if not sel:
            return
        row = self._skill_by_key(sel[0])
        if not row:
            return
        self._value_popup(
            title="Edit effect time",
            label=f"Skill {row.skill_id}  •  {row.name}  ({row.skill_type})  •  effect #{row.effect_no}",
            initial=row.new_time,
            callback=lambda v: self._apply_one_skill(row, v),
        )

    def _apply_one_skill(self, row: SkillRow, value: str) -> None:
        v = value.strip()
        if not _validate_number(v, "Time"):
            return
        row.new_time = v
        self.refresh_skills()

    # ── Skills — save ──────────────────────────────────────────────────────────

    def save_skills(self) -> None:
        if not self.skill_file:
            messagebox.showwarning("No file", "Open a skills XML first.")
            return
        changed = [r for r in self.skill_rows if r.changed]
        if not changed:
            messagebox.showinfo("No changes", "No skill time changes to save.")
            return
        text = self.skill_text
        for r in sorted(changed, key=lambda x: x.start, reverse=True):
            old_tag = text[r.start:r.end]
            new_tag = re.sub(r'time="[^"]+"', f'time="{r.new_time}"', old_tag, count=1)
            text = text[:r.start] + new_tag + text[r.end:]
        b = backup(self.skill_file)
        write_file(self.skill_file, text)
        for r in changed:
            log(f"Skill {r.skill_id} {r.name} effect {r.effect_no}: "
                f"{r.old_time} -> {r.new_time} [{self.skill_file.name}]")
            r.old_time = r.new_time
        self.skill_text = text
        self.refresh_skills()
        self.status_var.set(f"Saved {len(changed)} change(s) to {self.skill_file.name}")
        messagebox.showinfo("Saved", f"Saved {len(changed)} skill change(s).\nBackup: {b.name}")

    # ── Drops — open / parse / display ────────────────────────────────────────

    def open_npcs(self) -> None:
        path = filedialog.askopenfilename(
            initialdir=str(NPCS_DIR),
            filetypes=[("XML files", "*.xml"), ("All files", "*.*")],
        )
        if not path:
            return
        self.npc_file = Path(path)
        self.npc_text = read_file(self.npc_file)
        self.npc_label.config(text=self._rel(self.npc_file), foreground="black")
        self.title(f"aCis Datapack Editor — {self.npc_file.name}")
        self._parse_npcs()
        self.refresh_drops()
        self.status_var.set(
            f"Loaded {self.npc_file.name}  ({len(self.npcs)} NPCs, {len(self.drop_rows)} drops)"
        )

    def _parse_npcs(self) -> None:
        self.drop_rows.clear()
        self.npcs.clear()
        npc_re = re.compile(
            r'<npc\s+id="([^"]+)"[^>]*name="([^"]*)"[^>]*>.*?</npc>', re.DOTALL
        )
        cat_re = re.compile(
            r'<category\s+type="([^"]+)"\s+chance="([^"]+)"[^>]*>(.*?)</category>',
            re.DOTALL,
        )
        drop_re = re.compile(
            r'<drop\s+itemid="([^"]+)"\s+min="([^"]+)"\s+max="([^"]+)"\s+chance="([^"]+)"\s*/>'
        )
        type_re = re.compile(r'<set\s+name="type"\s+val="([^"]+)"\s*/>')

        for nm in npc_re.finditer(self.npc_text):
            block = nm.group(0)
            tm = type_re.search(block)
            npc_type = tm.group(1) if tm else ""
            npc = NpcBlock(
                key=f"npc:{nm.group(1)}:{nm.start()}",
                npc_id=nm.group(1),
                name=nm.group(2),
                npc_type=npc_type,
                start=nm.start(),
                end=nm.end(),
                block=block,
            )
            self.npcs.append(npc)
            for cm in cat_re.finditer(block):
                for dm in drop_re.finditer(cm.group(3)):
                    start = nm.start() + cm.start(3) + dm.start()
                    end = nm.start() + cm.start(3) + dm.end()
                    key = f"drop:{npc.npc_id}:{dm.group(1)}:{start}"
                    self.drop_rows.append(
                        DropRow(
                            key=key,
                            npc_id=npc.npc_id,
                            npc_name=npc.name,
                            npc_type=npc.npc_type,
                            cat_type=cm.group(1),
                            cat_chance=cm.group(2),
                            item_id=dm.group(1),
                            old_min=dm.group(2),
                            old_max=dm.group(3),
                            old_chance=dm.group(4),
                            new_min=dm.group(2),
                            new_max=dm.group(3),
                            new_chance=dm.group(4),
                            start=start,
                            end=end,
                            line=dm.group(0).strip(),
                        )
                    )

    def refresh_drops(self) -> None:
        self.drop_tree.delete(*self.drop_tree.get_children())
        f = self.drop_filter.get().lower().strip()
        shown = 0
        for r in self.drop_rows:
            hay = (
                f"{r.npc_id} {r.npc_name} {r.npc_type} {r.cat_type} {r.item_id}"
            ).lower()
            if f and f not in hay:
                continue
            tags: tuple[str, ...] = ("changed",) if r.changed else ()
            self.drop_tree.insert(
                "", "end", iid=r.key,
                values=(
                    r.npc_id, r.npc_name, r.npc_type,
                    f"{r.cat_type} / {r.cat_chance}",
                    r.item_id,
                    f"{r.old_min} / {r.old_max} / {r.old_chance}",
                    f"{r.new_min} / {r.new_max} / {r.new_chance}",
                    r.line,
                ),
                tags=tags,
            )
            shown += 1
        total_changed = sum(1 for r in self.drop_rows if r.changed)
        self.drop_status.config(
            text=f"Showing {shown} of {len(self.drop_rows)} drops   "
                 f"|   {total_changed} pending change(s)"
        )

    def _drop_by_key(self, key: str) -> Optional[DropRow]:
        return next((r for r in self.drop_rows if r.key == key), None)

    # ── Drops — editing actions ────────────────────────────────────────────────

    def edit_drop_popup(self) -> None:
        """Bulk-edit min / max / chance for all selected drops in one popup."""
        sel = self.drop_tree.selection()
        if not sel:
            messagebox.showinfo("Nothing selected", "Select one or more drop rows first.")
            return
        rows = [r for k in sel if (r := self._drop_by_key(k)) is not None]
        if not rows:
            return

        win = tk.Toplevel(self)
        win.title(f"Edit {len(rows)} drop(s)")
        win.resizable(False, False)

        if len(rows) == 1:
            r0 = rows[0]
            header = f"NPC {r0.npc_id}  {r0.npc_name}  •  item {r0.item_id}  •  cat {r0.cat_type}"
            defaults = (r0.new_min, r0.new_max, r0.new_chance)
        else:
            names = sorted({r.npc_name for r in rows})
            preview = ", ".join(names[:4]) + ("…" if len(names) > 4 else "")
            header = f"{len(rows)} drops across: {preview}"
            defaults = ("", "", "")

        ttk.Label(win, text=header, wraplength=440, justify="left",
                  font=("Segoe UI", 10, "bold")).pack(padx=14, pady=(12, 2))

        if len(rows) > 1:
            ttk.Label(
                win,
                text="Leave a field empty to keep each drop's original value.",
                foreground="gray",
            ).pack(padx=14, pady=(0, 6))

        frame = ttk.Frame(win)
        frame.pack(padx=14, pady=4, fill="x")

        labels = ["Min quantity", "Max quantity", "Drop chance"]
        vars_: list[tk.StringVar] = []
        entries: list[ttk.Entry] = []
        for i, (label, default) in enumerate(zip(labels, defaults)):
            ttk.Label(frame, text=label, width=16, anchor="e").grid(
                row=i, column=0, padx=(0, 8), pady=5, sticky="e"
            )
            var = tk.StringVar(value=default)
            ent = ttk.Entry(frame, textvariable=var, width=22)
            ent.grid(row=i, column=1, pady=5, sticky="w")
            vars_.append(var)
            entries.append(ent)

        entries[0].focus()

        def ok() -> None:
            mn, mx, ch = [v.get().strip() for v in vars_]
            for row in rows:
                if mn:
                    row.new_min = mn
                if mx:
                    row.new_max = mx
                if ch:
                    row.new_chance = ch
            self.refresh_drops()
            self.status_var.set(
                f"Applied to {len(rows)} drop(s).  Click Save to write the file."
            )
            win.destroy()

        btn_frame = ttk.Frame(win)
        btn_frame.pack(fill="x", padx=14, pady=(8, 14))
        ttk.Button(btn_frame, text=f"Apply to {len(rows)} drop(s)", command=ok).pack(side="right")
        ttk.Button(btn_frame, text="Cancel", command=win.destroy).pack(side="right", padx=6)

        win.bind("<Return>", lambda _: ok())
        win.bind("<Escape>", lambda _: win.destroy())
        win.transient(self)
        win.grab_set()

    def reset_drop_selected(self) -> None:
        for key in self.drop_tree.selection():
            row = self._drop_by_key(key)
            if row:
                row.new_min = row.old_min
                row.new_max = row.old_max
                row.new_chance = row.old_chance
        self.refresh_drops()

    def select_all_drops(self) -> None:
        self.drop_tree.selection_set(self.drop_tree.get_children())

    def add_boss_template_popup(self) -> None:
        if not self.npc_file:
            messagebox.showwarning("No file", "Open an NPC XML first.")
            return
        npc_ids = self._selected_npc_ids()
        if not npc_ids:
            messagebox.showwarning(
                "Select NPCs",
                "Select at least one drop row belonging to the NPCs you want to modify.",
            )
            return

        win = tk.Toplevel(self)
        win.title(f"Add boss drop template to {len(npc_ids)} NPC(s)")
        win.resizable(False, False)

        frame = ttk.Frame(win)
        frame.pack(padx=14, pady=10, fill="x")

        field_defs = [
            ("Item ID",          "57"),
            ("Min quantity",     "1"),
            ("Max quantity",     "1"),
            ("Drop chance %",    "100.0"),
            ("Category type",    "DROP"),
            ("Category chance %","100.0"),
        ]
        fields: list[tk.StringVar] = []
        for i, (label, initial) in enumerate(field_defs):
            ttk.Label(frame, text=label, width=20, anchor="e").grid(
                row=i, column=0, padx=(0, 8), pady=5, sticky="e"
            )
            var = tk.StringVar(value=initial)
            ttk.Entry(frame, textvariable=var, width=24).grid(row=i, column=1, pady=5, sticky="w")
            fields.append(var)

        def ok() -> None:
            item, mn, mx, ch, ct, cc = [v.get().strip() for v in fields]
            self._add_drop_template_to_npcs(npc_ids, item, mn, mx, ch, ct, cc)
            win.destroy()

        btn_frame = ttk.Frame(win)
        btn_frame.pack(fill="x", padx=14, pady=(0, 14))
        ttk.Button(btn_frame, text=f"Add to {len(npc_ids)} NPC(s)", command=ok).pack(side="right")
        ttk.Button(btn_frame, text="Cancel", command=win.destroy).pack(side="right", padx=6)
        win.transient(self)
        win.grab_set()

    def _selected_npc_ids(self) -> set[str]:
        out: set[str] = set()
        for key in self.drop_tree.selection():
            row = self._drop_by_key(key)
            if row:
                out.add(row.npc_id)
        return out

    def _add_drop_template_to_npcs(
        self,
        npc_ids: set[str],
        item: str, mn: str, mx: str, ch: str, ct: str, cc: str,
    ) -> None:
        if not self.npc_file:
            return
        text = self.npc_text
        count = 0
        for npc in sorted(
            [n for n in self.npcs if n.npc_id in npc_ids],
            key=lambda n: n.start, reverse=True,
        ):
            block = text[npc.start:npc.end]
            entry = (
                f'\t\t\t<category type="{ct}" chance="{cc}">\n'
                f'\t\t\t\t<drop itemid="{item}" min="{mn}" max="{mx}" chance="{ch}"/>\n'
                f'\t\t\t</category>\n'
            )
            if "\t\t</drops>" in block:
                block = block.replace("\t\t</drops>", entry + "\t\t</drops>", 1)
            elif "\t\t<skills>" in block:
                block = block.replace(
                    "\t\t<skills>",
                    f"\t\t<drops>\n{entry}\t\t</drops>\n\t\t<skills>",
                    1,
                )
            else:
                block = block.replace(
                    "\t</npc>",
                    f"\t\t<drops>\n{entry}\t\t</drops>\n\t</npc>",
                    1,
                )
            text = text[:npc.start] + block + text[npc.end:]
            count += 1
            log(
                f"NPC {npc.npc_id} {npc.name}: added template "
                f"item={item} min={mn} max={mx} chance={ch} cat={ct}/{cc}"
            )
        self.npc_text = text
        self._parse_npcs()
        self.refresh_drops()
        self.status_var.set(f"Staged drop template for {count} NPC(s).  Click Save to write.")
        messagebox.showinfo(
            "Staged",
            f"Staged drop template for {count} NPC(s).\nClick Save to write the file.",
        )

    # ── Drops — save ──────────────────────────────────────────────────────────

    def save_npcs(self) -> None:
        if not self.npc_file:
            messagebox.showwarning("No file", "Open an NPC XML first.")
            return
        changed = [r for r in self.drop_rows if r.changed]
        text = self.npc_text
        for r in sorted(changed, key=lambda x: x.start, reverse=True):
            old_tag = text[r.start:r.end]
            new_tag = re.sub(r'min="[^"]+"',    f'min="{r.new_min}"',    old_tag, count=1)
            new_tag = re.sub(r'max="[^"]+"',    f'max="{r.new_max}"',    new_tag, count=1)
            new_tag = re.sub(r'chance="[^"]+"', f'chance="{r.new_chance}"', new_tag, count=1)
            text = text[:r.start] + new_tag + text[r.end:]
        if not changed and text == read_file(self.npc_file):
            messagebox.showinfo("No changes", "No NPC drop changes to save.")
            return
        b = backup(self.npc_file)
        write_file(self.npc_file, text)
        for r in changed:
            log(
                f"NPC {r.npc_id} {r.npc_name} item {r.item_id}: "
                f"{r.old_min}/{r.old_max}/{r.old_chance} -> "
                f"{r.new_min}/{r.new_max}/{r.new_chance} [{self.npc_file.name}]"
            )
            r.old_min, r.old_max, r.old_chance = r.new_min, r.new_max, r.new_chance
        self.npc_text = text
        self.refresh_drops()
        self.status_var.set(f"Saved {len(changed)} change(s) to {self.npc_file.name}")
        messagebox.showinfo(
            "Saved",
            f"Saved NPC XML.  Edited drops: {len(changed)}\nBackup: {b.name}",
        )

    # ── Generic helpers ────────────────────────────────────────────────────────

    def _value_popup(
        self,
        title: str,
        label: str,
        initial: str,
        callback: Callable[[str], None],
    ) -> None:
        win = tk.Toplevel(self)
        win.title(title)
        win.resizable(False, False)
        ttk.Label(win, text=label, wraplength=340).pack(anchor="w", padx=12, pady=(12, 4))
        var = tk.StringVar(value=initial)
        ent = ttk.Entry(win, textvariable=var, width=24)
        ent.pack(padx=12, pady=4)
        ent.select_range(0, "end")

        def ok() -> None:
            callback(var.get())
            win.destroy()

        bf = ttk.Frame(win)
        bf.pack(fill="x", padx=12, pady=(4, 12))
        ttk.Button(bf, text="Apply", command=ok).pack(side="right")
        ttk.Button(bf, text="Cancel", command=win.destroy).pack(side="right", padx=6)
        ent.focus()
        win.bind("<Return>", lambda _: ok())
        win.bind("<Escape>", lambda _: win.destroy())
        win.transient(self)
        win.grab_set()

    @staticmethod
    def _sort_tree(tree: ttk.Treeview, col: str) -> None:
        items = [(tree.set(k, col), k) for k in tree.get_children("")]
        items.sort(key=lambda x: x[0].lstrip("-").zfill(12))
        for i, (_, k) in enumerate(items):
            tree.move(k, "", i)

    def _rel(self, p: Path) -> str:
        try:
            return str(p.relative_to(ROOT))
        except ValueError:
            return str(p)


def _validate_number(value: str, label: str) -> bool:
    try:
        float(value)
        return True
    except ValueError:
        messagebox.showerror("Invalid input", f"{label} must be a number (e.g. 3600 or 100.0).")
        return False


_HELP_TEXT = """\
aCis Datapack GUI Editor — v2
══════════════════════════════════════════════════════

BUFF / SKILL TIMES TAB
───────────────────────
1. Click "Open skills XML…" → choose a file from data/xml/skills
   (e.g. 1000-1099.xml contains Prophet/PP buffs).
2. Use the Filter box to narrow by skill id or name.
   Tick "BUFF only" to show only BUFF-type skills instantly.
3. Select any rows (Shift+click ranges, Ctrl+click individual, Ctrl+A for all visible).
4. Enter the new duration in seconds, then click:
     • "Apply to selected"   — changes only the highlighted rows
     • "Apply to all visible" — changes everything currently shown
5. Rows with pending changes turn yellow.
   Double-click any row to edit its time individually in a popup.
   "Reset selected" reverts highlighted rows to their original values.
6. Click "Save (Ctrl+S)" once when ready.
   One timestamped backup is created and every change is logged.

NPC DROPS TAB
──────────────
1. Click "Open NPC XML…" → choose a file from data/xml/npcs
   (e.g. 29000-29999.xml contains Grand Bosses).
2. Use the Filter box or the Monster / Boss / GrandBoss quick buttons.
3. Select one or more drop rows (Shift+click, Ctrl+click, or Ctrl+A).
4. Click "Edit selected drop(s)…"
   → A single popup appears for ALL selected rows at once.
   → Set min qty, max qty, and/or drop chance.
   → Leave a field blank to keep each drop's current value unchanged.
   → Confirm with Enter or the Apply button.
5. Yellow rows have pending changes.  "Reset selected" reverts them.
6. Click "Save (Ctrl+S)" once when ready.

BOSS DROP TEMPLATE
───────────────────
• Select rows that belong to the boss NPCs you want to modify.
• Click "Add boss template…" and fill in item ID, qty, chance, and category.
• Click "Add to N NPC(s)" to stage the new drop in memory.
• Click Save to write the file.

KEYBOARD SHORTCUTS
───────────────────
  Ctrl+S    Save the active tab's file
  Ctrl+A    Select all visible rows in the active tab
  Enter     Confirm popup dialogs
  Escape    Cancel popup dialogs

SAFETY
───────
• Nothing is written to disk until you click Save.
• Every save creates a timestamped backup in:
    tools/datapack_editor_backups/
• Every save appends a change record to:
    tools/datapack_editor_changes.log
• Restart the game server after editing datapack XML files.

BUILDING A STANDALONE .EXE (Windows)
──────────────────────────────────────
  1. pip install pyinstaller
  2. Run  build_exe.bat  (located in the same folder as this file)
  The .exe will appear in  tools\\dist\\AcisDatapackEditor.exe
  — no Python installation required on the target machine.
"""


if __name__ == "__main__":
    Editor().mainloop()
