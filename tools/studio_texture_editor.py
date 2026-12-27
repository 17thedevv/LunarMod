"""LunarMod Studio's local Texture2D companion and scriptable entry point."""

import argparse
import json
from collections import Counter
from pathlib import Path

from unity_texture_adapter import TextureBundle


def run_cli(args):
    session = TextureBundle(args.bundle, args.sha256)
    if args.command == "inspect":
        report = {
            "sha256": session.sha,
            "objects": [{"serializedFile": file, "pathId": str(path_id), "class": kind}
                        for file, path_id, kind in session.objects],
            "textures": [{"serializedFile": file, "pathId": str(path_id), **metadata, "unsupported": issue}
                         for (file, path_id, _), metadata, issue in session.textures()],
        }
        print(json.dumps(report, indent=2, ensure_ascii=True))
        return
    identity = (args.serialized_file, args.path_id, "Texture2D")
    if args.command == "export-png":
        pixels = session.preview(identity)
        with args.output.open("xb") as png:
            pixels.save(png, format="PNG")
    else:
        receipt = session.export(identity, args.png, args.output, args.resource_path)
        print(json.dumps(receipt, indent=2, ensure_ascii=True))


def run_gui():
    import tkinter as tk
    from tkinter import filedialog, messagebox, ttk

    from PIL import ImageTk

    window = tk.Tk()
    window.title("LunarMod Studio · Texture2D")
    window.geometry("1050x680")
    window.minsize(760, 500)
    session = None
    replacement = None
    image = None
    imported_image = None
    texture_ids = {}
    status = tk.StringVar(value="Chọn bundle UnityFS mà bạn có quyền chỉnh sửa.")
    source_text = tk.StringVar()
    path = tk.StringVar()

    def show_error(error):
        messagebox.showerror("Texture2D", str(error), parent=window)

    def open_bundle():
        nonlocal session, replacement
        filename = filedialog.askopenfilename(title="Chọn AssetBundle")
        if not filename:
            return
        try:
            loaded = TextureBundle(filename)
            entries = list(loaded.textures())
        except Exception as error:
            show_error(error)
            return
        session = loaded
        replacement = None
        source_text.set(f"{loaded.source.name} · {len(loaded.objects)} object · {len(entries)} Texture2D")
        counts = Counter(identity[2] for identity in loaded.objects)
        status.set(" · ".join(f"{kind} × {count}" for kind, count in counts.most_common(6)))
        table.delete(*table.get_children())
        texture_ids.clear()
        preview.configure(image="")
        imported_preview.configure(image="")
        set_active(False)
        for identity, metadata, issue in entries:
            item = table.insert("", "end", text=metadata["name"], values=(
                identity[0], identity[1], f"{metadata['width']} × {metadata['height']}",
                issue or "BC1 · inline · 1 mip",
            ))
            texture_ids[item] = identity, issue

    def set_active(editable):
        export_png.state(["!disabled"] if editable else ["disabled"])
        select_png.state(["!disabled"] if editable else ["disabled"])
        save_bundle.state(["!disabled"] if editable and replacement else ["disabled"])

    def select_texture(_):
        nonlocal image, replacement
        replacement = None
        preview.configure(image="")
        imported_preview.configure(image="")
        selection = table.selection()
        if not selection:
            set_active(False)
            return
        identity, issue = texture_ids[selection[0]]
        set_active(not issue)
        status.set(issue or f"Texture2D · PathID {identity[1]}")
        if not issue:
            try:
                png = session.preview(identity)
                png.thumbnail((360, 250))
                image = ImageTk.PhotoImage(png)
                preview.configure(image=image)
            except Exception as error:
                set_active(False)
                show_error(error)

    def write_png():
        filename = filedialog.asksaveasfilename(defaultextension=".png", filetypes=[("PNG", "*.png")])
        if filename:
            try:
                pixels = session.preview(texture_ids[table.selection()[0]][0])
                if Path(filename).resolve() == session.source:
                    raise ValueError("Chọn đường dẫn khác với bundle gốc.")
                pixels.save(filename, format="PNG")
                status.set(f"Đã xuất {Path(filename).name}.")
            except Exception as error:
                show_error(error)

    def choose_png():
        nonlocal replacement, imported_image
        filename = filedialog.askopenfilename(title="Chọn PNG thay thế", filetypes=[("PNG", "*.png")])
        if filename:
            try:
                pixels = session.preview_replacement(texture_ids[table.selection()[0]][0], filename)
            except Exception as error:
                show_error(error)
                return
            pixels.thumbnail((360, 250))
            imported_image = ImageTk.PhotoImage(pixels)
            imported_preview.configure(image=imported_image)
            replacement = Path(filename)
            status.set(f"Ảnh thay thế: {replacement.name}")
            set_active(True)

    def write_bundle():
        folder = filedialog.asksaveasfilename(title="Đặt tên thư mục đầu ra", initialfile="texture-edit")
        if folder:
            try:
                identity = texture_ids[table.selection()[0]][0]
                receipt = session.export(identity, replacement, folder, path.get().strip() or None)
                status.set(f"Đã ghi {Path(folder).name} · SHA-256 {receipt['outputSha256'][:16]}…")
            except Exception as error:
                show_error(error)

    pane = ttk.Frame(window, padding=12)
    pane.pack(fill="both", expand=True)
    top = ttk.Frame(pane)
    top.pack(fill="x", pady=(0, 10))
    ttk.Button(top, text="Mở AssetBundle…", command=open_bundle).pack(side="left")
    ttk.Label(top, textvariable=source_text).pack(side="left", padx=12)
    listing = ttk.Frame(pane)
    listing.pack(fill="both", expand=True)
    table = ttk.Treeview(listing, columns=("file", "id", "size", "status"), selectmode="browse", height=9)
    specs = (("#0", "Texture2D", 195), ("file", "SerializedFile", 205), ("id", "PathID", 160),
             ("size", "Kích thước", 95), ("status", "Profile", 210))
    for column, title, width in specs:
        table.heading(column, text=title)
        table.column(column, width=width)
    table.pack(side="left", fill="both", expand=True)
    scrollbar = ttk.Scrollbar(listing, command=table.yview)
    scrollbar.pack(side="right", fill="y")
    table.configure(yscrollcommand=scrollbar.set)
    table.bind("<<TreeviewSelect>>", select_texture)
    previews = ttk.Frame(pane)
    previews.pack(fill="x", pady=8)
    preview = ttk.Label(previews, text="Gốc", compound="top", anchor="center")
    imported_preview = ttk.Label(previews, text="PNG thay thế", compound="top", anchor="center")
    for image_panel in (preview, imported_preview):
        image_panel.pack(side="left", fill="x", expand=True)
    ttk.Label(pane, text="Đường dẫn overlay (để trống nếu chỉ xuất bundle)").pack(anchor="w")
    ttk.Entry(pane, textvariable=path).pack(fill="x", pady=(4, 8))
    actions = ttk.Frame(pane)
    actions.pack(fill="x")
    export_png = ttk.Button(actions, text="Xuất PNG gốc…", command=write_png)
    select_png = ttk.Button(actions, text="Chọn PNG thay thế…", command=choose_png)
    save_bundle = ttk.Button(actions, text="Xuất bundle đã xác minh…", command=write_bundle)
    for button in (export_png, select_png, save_bundle):
        button.pack(side="left", padx=(0, 6))
    set_active(False)
    ttk.Label(pane, textvariable=status, wraplength=950).pack(anchor="w", pady=(8, 0))
    window.mainloop()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command")
    for name in ("inspect", "export-png", "replace"):
        command = commands.add_parser(name)
        command.add_argument("bundle", type=Path)
        command.add_argument("--sha256")
        if name != "inspect":
            command.add_argument("--serialized-file", required=True)
            command.add_argument("--path-id", type=int, required=True)
            command.add_argument("--output", type=Path, required=True)
        if name == "replace":
            command.add_argument("--png", type=Path, required=True)
            command.add_argument("--resource-path")
    args = parser.parse_args()
    try:
        run_cli(args) if args.command else run_gui()
    except (OSError, ValueError, RuntimeError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
