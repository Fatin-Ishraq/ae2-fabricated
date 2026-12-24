"""Convert the AE2 guidebook (GuideME markdown) into an Oracle Index book.

GuideME, the guidebook engine of upstream AE2, is NeoForge-only. Oracle Index (https://modrinth.com/mod/oracle-index)
runs on Fabric 1.21.1 and reads books from resources, so the port ships the AE2 guide as an Oracle Index book:

- every page that documents items (front matter "item_ids") becomes a *content* page with those ids. Oracle Index
  then opens it when the player holds ALT over one of the items' tooltips, and "[text](@ae2:item)" links work.
- every other page becomes a *docs* page (the browsable manual).
- GameScene and BlockImage tags (3D renders) become the static renders of the official online guide, downloaded
  from guide.appliedenergistics.org. Scene annotations become a list of notes under the picture.
- RecipeFor / Recipe become an Oracle "CraftingRecipe" grid for crafting-table recipes, and a text line for the
  other recipe types (inscriber, charger, transform, smithing, ...).
- ItemLink, ItemImage, ItemIcon, ItemGrid, CategoryIndex and SubPages become markdown.

It also writes assets/ae2fabric/oracle_guide_pages.json, which maps GuideME page ids to book entries, so the guide
item and the "?" buttons of AE2 screens can open the right page.

Text and translations of AE2 are CC0; textures, models and the rendered scenes are (c) the AE2 authors,
CC BY-NC-SA 3.0. See the "About this book" page the script writes.

Usage:
  python tools/convert_guide_to_oracle.py --guide <upstream guidebook dir> [--vanilla-lang <minecraft 1.21.1 jar
         or en_us.json>] [--out <book dir>] [--site <online guide base url>] [--cache <dir>] [--no-fetch]

Safe to re-run: it regenerates the book's docs/, content/ and assets/ folders.
"""
import argparse
import html
import json
import os
import posixpath
import re
import shutil
import sys
import tempfile
import urllib.parse
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
PORT = os.path.join(HERE, "..", "port")
RESOURCE_ROOTS = [os.path.join(PORT, "src", "generated", "resources"), os.path.join(PORT, "src", "main", "resources")]
DEFAULT_OUT = os.path.join(PORT, "src", "main", "resources", "assets", "oracle_index", "books", "ae2")
PAGE_MAP_OUT = os.path.join(PORT, "src", "main", "resources", "assets", "ae2fabric", "oracle_guide_pages.json")
DEFAULT_SITE = "https://guide.appliedenergistics.org/1.21.1/"
WIKI_ID = "ae2"

CATEGORY_NAMES = {
    "devices": "Devices",
    "machines": "Machines",
    "network infrastructure": "Network Infrastructure",
    "misc ingredients blocks": "Ingredients and Blocks",
    "tools": "Tools",
}

# Common convention tags that AE2 recipes use but that are defined by Fabric API / vanilla, not by AE2.
TAG_FALLBACK = {
    "c:ingots/iron": "minecraft:iron_ingot",
    "c:ingots/gold": "minecraft:gold_ingot",
    "c:ingots/copper": "minecraft:copper_ingot",
    "c:ingots/netherite": "minecraft:netherite_ingot",
    "c:gems/diamond": "minecraft:diamond",
    "c:gems/emerald": "minecraft:emerald",
    "c:gems/quartz": "minecraft:quartz",
    "c:gems/amethyst": "minecraft:amethyst_shard",
    "c:gems/lapis": "minecraft:lapis_lazuli",
    "c:dusts/redstone": "minecraft:redstone",
    "c:dusts/glowstone": "minecraft:glowstone_dust",
    "c:glass_blocks": "minecraft:glass",
    "c:glass_blocks/cheap": "minecraft:glass",
    "c:glass_blocks/colorless": "minecraft:glass",
    "c:glass_panes": "minecraft:glass_pane",
    "c:chests": "minecraft:chest",
    "c:chests/wooden": "minecraft:chest",
    "c:rods/wooden": "minecraft:stick",
    "c:storage_blocks/iron": "minecraft:iron_block",
    "c:storage_blocks/quartz": "minecraft:quartz_block",
    "c:storage_blocks/redstone": "minecraft:redstone_block",
    "c:ender_pearls": "minecraft:ender_pearl",
    "c:stones": "minecraft:stone",
    "c:cobblestones": "minecraft:cobblestone",
    "c:dyes": "minecraft:white_dye",
    "c:slime_balls": "minecraft:slime_ball",
    "c:leathers": "minecraft:leather",
    "c:strings": "minecraft:string",
    "c:feathers": "minecraft:feather",
    "c:gunpowders": "minecraft:gunpowder",
    "c:obsidians": "minecraft:obsidian",
    "c:sands": "minecraft:sand",
    "c:wooden_chests": "minecraft:chest",
    "minecraft:planks": "minecraft:oak_planks",
    "minecraft:wooden_slabs": "minecraft:oak_slab",
    "minecraft:logs": "minecraft:oak_log",
    "minecraft:wool": "minecraft:white_wool",
}

problems = []


def problem(msg):
    problems.append(msg)


# ---------------------------------------------------------------- inputs

def parse_front_matter(text):
    """Small parser for the front matter the AE2 guide uses: nested maps by indentation and '- ' lists."""
    if not text.startswith("---"):
        return {}, text
    end = text.find("\n---", 3)
    if end < 0:
        return {}, text
    raw = text[3:end].strip("\n")
    body = text[end + 4:].lstrip("\n")
    root = {}
    stack = [(-1, root)]
    last_key = None
    for line in raw.splitlines():
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip())
        s = line.strip()
        if s.startswith("- "):
            while len(stack) > 1 and stack[-1][0] >= indent and not isinstance(stack[-1][1], list):
                stack.pop()
            parent = stack[-1][1]
            if isinstance(parent, dict) and last_key is not None:
                lst = parent.get(last_key)
                if not isinstance(lst, list):
                    lst = []
                    parent[last_key] = lst
                lst.append(s[2:].strip().strip('"\''))
            continue
        while stack[-1][0] >= indent:
            stack.pop()
        key, _, value = s.partition(":")
        key = key.strip()
        value = value.strip()
        parent = stack[-1][1]
        if isinstance(parent, list):
            continue
        if value:
            parent[key] = value.strip('"\'')
            last_key = key
        else:
            child = {}
            parent[key] = child
            stack.append((indent, child))
            last_key = key
            # a following "- x" list at deeper indent replaces this dict with a list
            stack[-1] = (indent, child)
    # convert empty dicts that got list entries
    return root, body


def fix_lists(d):
    # parse_front_matter stores "key:\n- a" lists on the parent; empty dict placeholders may remain
    for k, v in list(d.items()):
        if isinstance(v, dict):
            if not v:
                d[k] = []
            else:
                fix_lists(v)
    return d


def load_pages(guide_dir):
    pages = {}
    for dirpath, _, files in os.walk(guide_dir):
        for f in files:
            if not f.endswith(".md"):
                continue
            full = os.path.join(dirpath, f)
            rel = os.path.relpath(full, guide_dir).replace(os.sep, "/")
            if rel.startswith("assets/"):
                continue
            with open(full, encoding="utf-8") as fh:
                text = fh.read()
            fm, body = parse_front_matter(text.replace("\r\n", "\n"))
            fix_lists(fm)
            nav = fm.get("navigation", {}) if isinstance(fm.get("navigation"), dict) else {}
            cats = fm.get("categories") or []
            if isinstance(cats, str):
                cats = [cats]
            ids = fm.get("item_ids") or []
            if isinstance(ids, str):
                ids = [ids]
            pages[rel] = {
                "rel": rel,
                "title": nav.get("title") or os.path.splitext(f)[0],
                "parent": nav.get("parent"),
                "icon": nav.get("icon"),
                "position": int(nav.get("position", 1000)) if str(nav.get("position", "")).lstrip("-").isdigit() else 1000,
                "categories": [c.strip() for c in cats],
                "item_ids": [qualify(i) for i in ids],
                "body": body,
            }
    return pages


def qualify(item_id):
    item_id = item_id.strip()
    return item_id if ":" in item_id else "ae2:" + item_id


def load_lang(vanilla):
    lang = {}
    for root in RESOURCE_ROOTS:
        p = os.path.join(root, "assets", "ae2", "lang", "en_us.json")
        if os.path.exists(p):
            with open(p, encoding="utf-8") as fh:
                lang.update(json.load(fh))
    if vanilla:
        if vanilla.endswith(".jar"):
            with zipfile.ZipFile(vanilla) as z:
                lang.update(json.loads(z.read("assets/minecraft/lang/en_us.json").decode("utf-8")))
        else:
            with open(vanilla, encoding="utf-8") as fh:
                lang.update(json.load(fh))
    return lang


def load_json_tree(sub):
    """Load every JSON under data/<ns>/<sub>/ from the resource roots. Returns {(ns, path): json}."""
    out = {}
    for root in RESOURCE_ROOTS:
        data = os.path.join(root, "data")
        if not os.path.isdir(data):
            continue
        for ns in os.listdir(data):
            base = os.path.join(data, ns, sub)
            for dirpath, _, files in os.walk(base):
                for f in files:
                    if f.endswith(".json"):
                        full = os.path.join(dirpath, f)
                        rel = os.path.relpath(full, base).replace(os.sep, "/")[:-5]
                        try:
                            with open(full, encoding="utf-8") as fh:
                                out[(ns, rel)] = json.load(fh)
                        except ValueError:
                            problem(f"unreadable json {full}")
    return out


# ---------------------------------------------------------------- the converter

class Converter:
    def __init__(self, args):
        self.args = args
        self.guide = args.guide
        self.out = args.out
        self.pages = load_pages(self.guide)
        self.lang = load_lang(args.vanilla_lang)
        self.recipes = load_json_tree("recipe")
        self.tags = load_json_tree(os.path.join("tags", "item"))
        self.by_result = {}
        for (ns, path), r in sorted(self.recipes.items()):
            res = result_of(r)
            if res:
                self.by_result.setdefault(res[0], []).append((f"{ns}:{path}", r))
        self.item_page = {}  # item id -> page rel
        for rel, p in sorted(self.pages.items()):
            for i in p["item_ids"]:
                self.item_page.setdefault(i, rel)
        self.site_images = {}
        self.copied_assets = set()
        self.config_defaults = None
        self.layout()

    # -------- names and links

    def name(self, item_id):
        ns, _, path = item_id.partition(":")
        for k in (f"item.{ns}.{path}", f"block.{ns}.{path}"):
            if k in self.lang:
                return self.lang[k]
        if ns == "minecraft" and self.args.vanilla_lang:
            problem(f"no name for {item_id}")
        return path.replace("_", " ").title()

    def item_ref(self, item_id):
        item_id = qualify(item_id)
        nm = self.name(item_id)
        if item_id in self.item_page:
            return f"[{nm}](@{item_id})"
        return f"**{nm}**"

    # -------- page layout

    def layout(self):
        """Decide where every page goes in the book."""
        content_folders = {p["rel"].split("/")[0] for p in self.pages.values() if p["item_ids"] and "/" in p["rel"]}
        for rel, p in self.pages.items():
            if p["item_ids"]:
                cat = p["categories"][0] if p["categories"] else "misc"
                folder = slug(cat)
                p["folder"] = folder
                p["out"] = f"content/{folder}/{slug(posixpath.splitext(posixpath.basename(rel))[0])}.mdx"
                p["link"] = "@" + p["item_ids"][0]
            else:
                stem = posixpath.splitext(rel)[0]
                d = posixpath.dirname(rel)
                if d in content_folders:
                    # a page inside a folder that otherwise only holds item pages: put it at the docs root,
                    # the folder's index page under the folder's name
                    stem = d if rel.endswith("-index.md") else posixpath.basename(stem)
                p["out"] = f"docs/{stem}.mdx"
                p["link"] = "$" + stem

    def resolve_link(self, target, page_rel):
        if re.match(r"^[a-z]+://", target):
            return target
        path, _, anchor = target.partition("#")
        if not path:
            return None  # same-page anchor: Oracle Index has no anchors
        if path.startswith("ae2:"):
            path = path[4:]
        full = posixpath.normpath(posixpath.join(posixpath.dirname(page_rel), path))
        p = self.pages.get(full)
        if p is None:
            problem(f"{page_rel}: link to unknown page {target}")
            return None
        return p["link"]

    # -------- recipes

    def ingredient(self, ing, where):
        if isinstance(ing, list):
            return self.ingredient(ing[0], where) if ing else ""
        if not isinstance(ing, dict):
            return ""
        if "item" in ing:
            return ing["item"]
        if "tag" in ing:
            return self.tag_item(ing["tag"], where)
        for key in ("base", "ingredients", "children"):
            if key in ing:
                return self.ingredient(ing[key], where)
        problem(f"{where}: unsupported ingredient {ing}")
        return ""

    def tag_item(self, tag, where, depth=0):
        if tag in TAG_FALLBACK:
            return TAG_FALLBACK[tag]
        if tag.startswith("c:dyes/"):
            return f"minecraft:{tag[7:]}_dye"
        ns, _, path = tag.partition(":")
        t = self.tags.get((ns, path))
        if t and depth < 5:
            for v in t.get("values", []):
                v = v["id"] if isinstance(v, dict) else v
                if v.startswith("#"):
                    r = self.tag_item(v[1:], where, depth + 1)
                    if r:
                        return r
                else:
                    return v
        problem(f"{where}: cannot pick an item for tag #{tag}")
        return ""

    def recipe_block(self, rid, r, where):
        t = r.get("type", "")
        res = result_of(r)
        if t == "minecraft:crafting_shaped":
            grid = [""] * 9
            keys = r.get("key", {})
            for y, row in enumerate(r.get("pattern", [])):
                for x, ch in enumerate(row):
                    if ch != " " and y < 3 and x < 3:
                        grid[y * 3 + x] = self.ingredient(keys.get(ch), where)
            return crafting_grid(grid, res)
        if t == "ae2:storage_cell_upgrade":
            return (f"**Cell upgrade** (crafting grid): {self.item_ref(r['input_cell'])} + "
                    f"{self.item_ref(r['input_component'])} → {self.item_ref(r['result_cell'])}, and you get "
                    f"{self.item_ref(r['result_component'])} back")
        if t in ("minecraft:crafting_shapeless", "ae2:quartz_cutting"):  # quartz cutting: the knife is kept
            grid = [self.ingredient(i, where) for i in r.get("ingredients", [])][:9]
            grid += [""] * (9 - len(grid))
            return crafting_grid(grid, res)
        out = self.result_text(res)
        if t == "ae2:inscriber":
            ing = r.get("ingredients", {})
            parts = [f"{side}: {self.item_ref(self.ingredient(ing[side], where))}"
                     for side in ("top", "middle", "bottom") if ing.get(side)]
            mode = "presses" if r.get("mode") == "press" else "inscribes (keeps the top and bottom items)"
            return f"**Inscriber** {mode}: " + ", ".join(parts) + f" → {out}"
        if t == "ae2:charger":
            return f"**Charger**: {self.item_ref(self.ingredient(r.get('ingredient'), where))} → {out}"
        if t == "ae2:transform":
            ins = " + ".join(self.item_ref(self.ingredient(i, where)) for i in r.get("ingredients", []))
            circ = r.get("circumstance", {})
            how = "thrown into water"
            if circ.get("type") == "explode":
                how = "caught in an explosion"
            elif circ.get("type") == "fluid" and circ.get("tag"):
                how = f"thrown into {circ['tag'].split(':')[-1].replace('_', ' ')}"
            return f"**In-world transformation**: {ins}, {how} → {out}"
        if t == "minecraft:smithing_transform":
            parts = [self.item_ref(self.ingredient(r.get(k), where)) for k in ("template", "base", "addition")]
            return f"**Smithing Table**: " + " + ".join(parts) + f" → {out}"
        if t in ("minecraft:smelting", "minecraft:blasting"):
            kind = "Furnace" if t == "minecraft:smelting" else "Blast Furnace"
            return f"**{kind}**: {self.item_ref(self.ingredient(r.get('ingredient'), where))} → {out}"
        if t == "minecraft:stonecutting":
            return f"**Stonecutter**: {self.item_ref(self.ingredient(r.get('ingredient'), where))} → {out}"
        if t == "ae2:crafting_unit_transform":
            return (f"**Upgrade**: use {self.item_ref(r['upgrade_item'])} on a "
                    f"{self.item_ref('ae2:crafting_unit')} → {self.item_ref(r['upgraded_block'])}")
        problem(f"{where}: recipe {rid} of type {t} has no text form")
        return None

    def result_text(self, res):
        if not res:
            return "?"
        txt = self.item_ref(res[0])
        return f"{res[1]} × {txt}" if res[1] > 1 else txt

    def recipe_for(self, item_id, where):
        item_id = qualify(item_id)
        cands = self.by_result.get(item_id, [])
        order = ["minecraft:crafting_shaped", "minecraft:crafting_shapeless", "ae2:quartz_cutting", "ae2:inscriber",
                 "ae2:charger",
                 "ae2:transform", "minecraft:smithing_transform", "ae2:crafting_unit_transform",
                 "minecraft:smelting", "minecraft:blasting", "minecraft:stonecutting"]
        cands = [c for c in cands if c[1].get("type") in order]
        if not cands:
            if not item_id.startswith("minecraft:"):
                problem(f"{where}: no recipe for {item_id}")
            return ""
        cands.sort(key=lambda c: order.index(c[1]["type"]))
        rid, r = cands[0]
        return self.recipe_block(rid, r, where) or ""

    # -------- site renders of 3D scenes and block images

    def site_page_url(self, rel):
        stem = posixpath.splitext(rel)[0]
        return self.args.site if stem == "index" else urllib.parse.urljoin(self.args.site, stem + "/")

    def fetch(self, url, binary=False):
        os.makedirs(self.args.cache, exist_ok=True)
        key = re.sub(r"[^A-Za-z0-9._-]", "_", url)[-180:]
        cached = os.path.join(self.args.cache, key)
        if not os.path.exists(cached):
            if self.args.no_fetch:
                return None
            req = urllib.request.Request(url, headers={"User-Agent": "ae2-guide-converter"})
            try:
                with urllib.request.urlopen(req, timeout=60) as resp:
                    data = resp.read()
            except Exception as e:  # noqa: BLE001 - report and continue
                problem(f"download failed {url}: {e}")
                return None
            with open(cached, "wb") as fh:
                fh.write(data)
        with open(cached, "rb") as fh:
            data = fh.read()
        return data if binary else data.decode("utf-8", "replace")

    def site_images_for(self, rel):
        if rel in self.site_images:
            return self.site_images[rel]
        found = {}
        url = self.site_page_url(rel)
        page = self.fetch(url)
        if page:
            for m in re.finditer(r'<img class="(game-scene|block-image)[^"]*"([^>]*)>', page):
                attrs = m.group(2)
                src = re.search(r'\ssrc="([^"]+)"', attrs)
                srcset = re.search(r'srcset="([^"]+)"', attrs)
                width = re.search(r'width:\s*calc\((\d+)px', attrs)
                if not src:
                    continue
                best = src.group(1)
                if srcset:  # prefer the 2x render for a sharper picture
                    for part in srcset.group(1).split(","):
                        bits = part.strip().split()
                        if len(bits) == 2 and bits[1] == "2x":
                            best = bits[0]
                n = re.search(r"_(scene|blockimage)(\d+)(?:@\d+)?\.[^/]+\.png$", best)
                if not n:
                    continue
                kind = "scene" if n.group(1) == "scene" else "blockimage"
                found[(kind, int(n.group(2)))] = (urllib.parse.urljoin(url, html.unescape(best)),
                                                  int(width.group(1)) if width else None)
        self.site_images[rel] = found
        return found

    def render_image(self, rel, kind, index):
        img = self.site_images_for(rel).get((kind, index))
        if not img:
            return None
        url, width = img
        data = self.fetch(url, binary=True)
        if not data:
            return None
        name = f"{slug(posixpath.splitext(rel)[0].replace('/', '_'))}_{kind}{index}.png"
        dest = os.path.join(self.out, "assets", WIKI_ID, "renders", name)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as fh:
            fh.write(data)
        if not width and data[:8] == b"\x89PNG\r\n\x1a\n":
            width = int.from_bytes(data[16:20], "big") // 2  # the 2x render
        w = f"{{width={width}}}" if width else ""
        return f"![](ae2:renders/{name}){w}"

    # -------- body conversion

    def copy_asset(self, page_rel, src):
        full = posixpath.normpath(posixpath.join(posixpath.dirname(page_rel), src))
        disk = os.path.join(self.guide, *full.split("/"))
        if not os.path.exists(disk):
            problem(f"{page_rel}: missing image {src}")
            return None
        name = full[len("assets/"):] if full.startswith("assets/") else full
        name = "/".join(slug_file(x) for x in name.split("/"))
        dest = os.path.join(self.out, "assets", WIKI_ID, *name.split("/"))
        if name not in self.copied_assets:
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            shutil.copyfile(disk, dest)
            self.copied_assets.add(name)
        return f"ae2:{name}"

    def inline(self, text, page_rel):
        """Inline tags and markdown links/images."""
        text = re.sub(r'<a\s+name="[^"]*"\s*>\s*</a>', "", text)
        text = re.sub(r"<br\s*/?>", "\n\n", text)
        text = re.sub(r'<a\s+href="([^"]+)"\s*>(.*?)</a>', r"[\2](\1)", text, flags=re.S)
        text = re.sub(r'<ItemLink\s+id="([^"]+)"[^>]*/>', lambda m: self.item_ref(m.group(1)), text)

        def item_image(m):
            iid = qualify(m.group(1))
            scale = re.search(r'scale="([\d.]+)"', m.group(0))
            px = int(16 * float(scale.group(1))) if scale else 16
            return f"![{self.name(iid)}](@{iid}){{width={max(16, min(px, 64))}}}"

        text = re.sub(r'<ItemImage\s+id="([^"]+)"[^>]*/>', item_image, text)
        text = re.sub(r'<ItemIcon\s+id="([^"]+)"[^>]*/>',
                      lambda m: f"![{self.name(qualify(m.group(1)))}](@{qualify(m.group(1))}){{item}}", text)

        def md_image(m):
            alt, src = m.group(1), m.group(2)
            if re.match(r"^[a-z]+://", src) or src.startswith("@") or ":" in src:
                return m.group(0)  # external, or already converted
            loc = self.copy_asset(page_rel, src)
            return f"![{alt}]({loc})" if loc else alt

        text = re.sub(r"!\[([^\]]*)\]\(([^)\s]+)\)", md_image, text)

        def md_link(m):
            label, target = m.group(1), m.group(2)
            if target.startswith("@") or target.startswith("$"):
                return m.group(0)
            dest = self.resolve_link(target, page_rel)
            return f"[{label}]({dest})" if dest else label

        text = re.sub(r"(?<!!)\[([^\]]+)\]\(([^)\s]+)\)", md_link, text)
        return text

    def visuals(self, rel, text):
        """Replace the outermost GameScene blocks (they can nest inside annotations) and the BlockImages."""
        out = []
        pos = 0
        depth = 0
        start = None
        for m in re.finditer(r'<GameScene\b[^>]*?data-n="(\d+)"[^>]*>|</GameScene>', text):
            if m.group(0).startswith("</"):
                depth -= 1
                if depth == 0 and start is not None:
                    out.append(self.block_images(rel, text[pos:start.start()]))
                    out.append(self.scene(rel, int(start.group(1)), text[start.end():m.start()]))
                    pos = m.end()
                    start = None
            else:
                if depth == 0:
                    start = m
                depth += 1
        out.append(self.block_images(rel, text[pos:]))
        return "".join(out)

    def block_images(self, rel, text):
        def one(m):
            n = int(re.search(r'data-n="(\d+)"', m.group(0)).group(1))
            img = self.render_image(rel, "blockimage", n)
            if img:
                return "\n\n" + img + "\n\n"
            bid = re.search(r'\sid="([^"]+)"', m.group(0))
            problem(f"{rel}: no online render for block image {n}, using the item icon")
            return f"\n\n![](@{qualify(bid.group(1))}){{width=64}}\n\n" if bid else ""

        return re.sub(r"<BlockImage\b[^>]*/>", one, text)

    def scene(self, rel, index, inner):
        img = self.render_image(rel, "scene", index)
        out = []
        if img:
            out.append(img + "\n")
        else:
            problem(f"{rel}: no online render for scene {index}")
            out.append(f"*(3D scene: see the [online guide]({self.site_page_url(rel)}))*")
        for m in re.finditer(r"<(BoxAnnotation|DiamondAnnotation|LineAnnotation)\b[^>]*?(?:/>|>(.*?)</\1>)",
                             inner, re.S):
            body = (m.group(2) or "").strip()
            if not body:
                continue
            body = self.visuals(rel, body)
            body = self.inline(body, rel)
            body = re.sub(r"</?(Row|Column)[^>]*>", " ", body)
            # Oracle Index always puts a picture on its own line, so the pictures of a note (item icons, nested
            # scenes, diagrams) follow the note
            picture = r"!\[[^\]]*\]\([^)]*\)(?:\{[^}]*\})?"
            pictures = [p.group(0) for p in re.finditer(picture, body)]
            text = " ".join(re.sub(picture, " ", body).split())
            if text:
                out.append(f"- {text}")
            for pic in pictures:
                out.append(f"\n{pic}\n")
        return "\n\n" + "\n".join(out) + "\n\n"

    def config_value(self, name, where):
        if self.config_defaults is None:
            self.config_defaults = {}
            src = os.path.join(PORT, "src", "main", "java", "appeng", "core", "AEConfig.java")
            if os.path.exists(src):
                with open(src, encoding="utf-8") as fh:
                    for m in re.finditer(r'define\(builder,\s*"([^"]+)",\s*([^,)]+)', fh.read()):
                        self.config_defaults[m.group(1)] = m.group(2).strip()
        v = self.config_defaults.get(name)
        if v is None:
            problem(f"{where}: unknown config value {name}")
            return name
        return re.sub(r"\.0$", "", v.rstrip("dDfFlL"))

    def convert_body(self, p):
        rel = p["rel"]
        body = p["body"]
        counter = iter(range(1, 10000))

        # The online guide numbers scenes and block images in the order their tags open (nested ones included)
        body = re.sub(r"<(GameScene|BlockImage)\b", lambda m: f'<{m.group(1)} data-n="{next(counter)}"', body)
        body = self.visuals(rel, body)

        body = re.sub(r'<div class="notification[^"]*">(.*?)</div>',
                      lambda m: f'\n\n<Callout variant="note">\n{m.group(1).strip()}\n</Callout>\n\n', body,
                      flags=re.S)
        body = re.sub(r'<ae2:ConfigValue\s+name="([^"]+)"\s*/>', lambda m: self.config_value(m.group(1), rel), body)

        def recipe_for(m):
            block = self.recipe_for(m.group(1), rel)
            return f"\n\n{block}\n\n" if block else ""

        body = re.sub(r'<RecipesFor\s+id="([^"]+)"[^>]*/>', recipe_for, body)
        body = re.sub(r'<RecipeFor\s+id="([^"]+)"[^>]*/>', recipe_for, body)

        def recipe_id(m):
            rid = m.group(1)
            ns, _, path = rid.partition(":") if ":" in rid else ("ae2", "", rid)
            r = self.recipes.get((ns, path))
            if r is None:
                problem(f"{rel}: unknown recipe {rid}")
                return ""
            block = self.recipe_block(rid, r, rel)
            return f"\n\n{block}\n\n" if block else ""

        body = re.sub(r'<Recipe\s+id="([^"]+)"[^>]*/>', recipe_id, body)

        def category_index(m):
            wanted = m.group(1).strip()
            items = sorted((q for q in self.pages.values() if wanted in q["categories"]), key=lambda q: q["title"])
            return "\n\n" + "\n".join(f"- [{q['title']}]({q['link']})" for q in items) + "\n\n"

        body = re.sub(r'<CategoryIndex\s+category="([^"]+)"[^>]*/>', category_index, body)

        def sub_pages(_):
            kids = sorted((q for q in self.pages.values() if q["parent"] == rel),
                          key=lambda q: (q["position"], q["title"]))
            return "\n\n" + "\n".join(f"- [{q['title']}]({q['link']})" for q in kids) + "\n\n"

        body = re.sub(r"<SubPages\s*/>", sub_pages, body)
        body = re.sub(r"</?ItemGrid>", "\n", body)
        body = re.sub(r"</?(Row|Column)\b[^>]*>", "\n", body)
        body = self.inline(body, rel)

        # GuideME pages start with "# Title"; Oracle Index shows the title itself
        body = re.sub(r"^\s*#\s+[^\n]*\n", "", body, count=1)

        no_code = re.sub(r"`[^`\n]*`", "", body)
        for m in re.finditer(r"</?[A-Za-z][A-Za-z0-9]*\b[^>]*>", no_code):
            tag = m.group(0)
            if not re.match(r"</?(center|div|span)>|<CraftingRecipe\b|</?Callout\b", tag):
                problem(f"{rel}: leftover tag {tag[:60]}")
        body = re.sub(r"\n{3,}", "\n\n", body).strip() + "\n"
        return body

    # -------- output

    def front_matter(self, p):
        lines = ["---", f"title: {p['title']}"]
        if p["item_ids"]:
            if len(p["item_ids"]) == 1:
                lines.append(f"id: {p['item_ids'][0]}")
            else:
                lines.append("id:")
                lines += [f"  - {i}" for i in p["item_ids"]]
        if p["icon"]:
            lines.append(f"icon: {qualify(p['icon'])}")
        lines.append("---")
        return "\n".join(lines) + "\n\n"

    def write_meta(self):
        folders = {}
        for p in self.pages.values():
            folders.setdefault(posixpath.dirname(p["out"]), []).append(p)
        for folder, items in folders.items():
            items.sort(key=lambda q: (q["position"], q["title"]))
            meta = {posixpath.basename(q["out"]): q["title"] for q in items}
            if folder == "docs":
                meta["about-this-book.mdx"] = "About this Book"
                # sub folders of docs, named after their index page
                for sub in sorted({posixpath.dirname(q["out"]) for q in self.pages.values()}):
                    if posixpath.dirname(sub) == "docs":
                        index = [q for q in self.pages.values()
                                 if posixpath.dirname(q["out"]) == sub and q["rel"].endswith("-index.md")]
                        name = index[0]["title"] if index else posixpath.basename(sub)
                        meta[posixpath.basename(sub)] = name
            write_json(os.path.join(self.out, *folder.split("/"), "_meta.json"), meta)
        content = {}
        for key in sorted({p["folder"] for p in self.pages.values() if p["item_ids"]},
                          key=lambda k: list(CATEGORY_NAMES).index(k.replace("_", " ")) if k.replace("_", " ") in CATEGORY_NAMES else 99):
            content[key] = CATEGORY_NAMES.get(key.replace("_", " "), key.replace("_", " ").title())
        write_json(os.path.join(self.out, "content", "_meta.json"), content)

    def run(self):
        for sub in ("docs", "content", "assets", "oracle_guide_pages.json"):
            if sub.endswith(".json"):
                if os.path.exists(os.path.join(self.out, sub)):
                    os.remove(os.path.join(self.out, sub))
                continue
            shutil.rmtree(os.path.join(self.out, sub), ignore_errors=True)
        os.makedirs(self.out, exist_ok=True)
        write_json(os.path.join(self.out, "sinytra-wiki.json"), {"id": WIKI_ID, "schema": "1"})
        page_map = {}
        for rel, p in sorted(self.pages.items()):
            text = self.front_matter(p) + self.convert_body(p)
            dest = os.path.join(self.out, *p["out"].split("/"))
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            with open(dest, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)
            page_map[rel] = f"oracle_index:books/{WIKI_ID}/{p['out']}"
        with open(os.path.join(self.out, "docs", "about-this-book.mdx"), "w", encoding="utf-8", newline="\n") as fh:
            fh.write(ABOUT)
        self.write_meta()
        write_json(PAGE_MAP_OUT if os.path.normpath(self.out) == os.path.normpath(os.path.abspath(DEFAULT_OUT)) else os.path.join(self.out, "oracle_guide_pages.json"),
                   page_map)
        return page_map


ABOUT = """---
title: About this Book
icon: ae2:guide
---

This book is the official Applied Energistics 2 guide, converted for Oracle Index by the Fabric port.
The original guide uses GuideME, which is only available on NeoForge.

What is different from the original:

- The 3D scenes are pictures. The online guide has the interactive versions: https://guide.appliedenergistics.org/
- Recipes that are not crafting-table recipes are shown as text.
- Hold **ALT** over an AE2 item to open its page.

Credits: the guide text is by the AE2 team and contributors (CC0). The textures, models and scene renders are
(c) AlgorithmX2, Ridanisaurus and the AE2 team, licensed CC BY-NC-SA 3.0. The renders come from
guide.appliedenergistics.org.
"""


def result_of(r):
    res = r.get("result")
    if isinstance(res, dict) and "id" in res:
        return res["id"], int(res.get("count", 1))
    if isinstance(res, str):
        return res, 1
    return None


def crafting_grid(grid, res):
    if not res:
        return None
    slots = ",\n        ".join(", ".join(f"'{s}'" for s in grid[i:i + 3]) for i in (0, 3, 6))
    return (f"<CraftingRecipe\n    slots={{[\n        {slots}\n    ]}}\n"
            f"    result=\"{res[0]}\"\n    count={{{res[1]}}}\n/>")


def slug(s):
    return re.sub(r"[^a-z0-9_.-]+", "_", s.strip().lower()).strip("_")


def slug_file(s):
    return re.sub(r"[^a-z0-9_.-]+", "_", s.lower())


def write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(data, fh, indent=2, ensure_ascii=False)
        fh.write("\n")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--guide", required=True, help="the upstream 'guidebook' folder")
    ap.add_argument("--out", default=DEFAULT_OUT)
    ap.add_argument("--vanilla-lang", help="Minecraft 1.21.1 client jar or its en_us.json, for vanilla item names")
    ap.add_argument("--site", default=DEFAULT_SITE, help="online guide base url, for the scene renders")
    ap.add_argument("--cache", default=os.path.join(tempfile.gettempdir(), "ae2-guide-site-cache"))
    ap.add_argument("--no-fetch", action="store_true", help="only use already downloaded renders")
    args = ap.parse_args()
    args.out = os.path.abspath(args.out)
    if not args.site.endswith("/"):
        args.site += "/"

    conv = Converter(args)
    page_map = conv.run()
    n_content = sum(1 for p in conv.pages.values() if p["item_ids"])
    print(f"pages: {len(page_map)} ({n_content} item pages, {len(page_map) - n_content} docs pages)")
    print(f"images copied: {len(conv.copied_assets)}, renders: "
          f"{sum(len(v) for v in conv.site_images.values())} found online")
    if problems:
        print(f"{len(problems)} problems:")
        for p in problems:
            print("  " + p)
    return 0


if __name__ == "__main__":
    sys.exit(main())
