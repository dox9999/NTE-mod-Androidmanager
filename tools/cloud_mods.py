#!/usr/bin/env python3
"""管理云端模组仓库 dox9999/NTE-mods：上传模组 zip、维护 mods.json 索引、在线验证下载。

用法：
    python3 tools/cloud_mods.py init
    python3 tools/cloud_mods.py add <模组.zip> [--id 英文id] [--name 显示名] [--file 英文文件名.zip]
                                   [--version 1.0] [--desc 简介] [--author 作者]
    python3 tools/cloud_mods.py remove <id>
    python3 tools/cloud_mods.py verify

token 从 /root/.config/gh_token 读取（需要 repo 权限）。
仓库结构：
  - main 分支根目录 mods.json：模组列表索引（App 读取它显示云端列表）。
  - tag 为 mods 的 Release：存放所有模组 zip 附件（不进 git 历史，下载不限速、链接不过期）。
"""

import argparse
import base64
import datetime
import hashlib
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile

REPO = "dox9999/NTE-mods"
TAG = "mods"
TOKEN_PATH = "/root/.config/gh_token"
API_BASE = "https://api.github.com"
UPLOAD_BASE = "https://uploads.github.com"

README_MD = """# NTE-mods（异环模组云端仓库）

本仓库为「异环模组管理器」（包名 `com.dox.ntemodmanager`）提供云端模组下载列表与安装包下载。

## 结构

- `mods.json`（`main` 分支根目录）：模组目录索引，App 在「下载」页读取它。
- Release 标签 `mods`：所有模组 zip 都放在这个 Release 的附件（Assets）里。

## 添加新模组（推荐用脚本，自动算大小/哈希并验证链接）

在管理器源码目录执行（需要环境里有 `/root/.config/gh_token`）：

```bash
python3 tools/cloud_mods.py add /路径/模组.zip --name "界面显示名" --version 1.0 --desc "简短介绍"
```

脚本会自动：
1. 把 zip 上传到 `dox9999/NTE-mods` 的 `mods` Release 附件（同名旧附件会被替换）；
2. 自动计算文件大小和 SHA-256，把条目写入 `mods.json` 的 `main` 分支；
3. 下载各线路验证文件 SHA-256 一致后才算完成。

删除条目：`python3 tools/cloud_mods.py remove <id>`；只检查链接：`python3 tools/cloud_mods.py verify`。

## 手动在 GitHub 网页添加（不用脚本也可以）

1. 打开 Releases 里标签为 `mods` 的 Release，上传你的 `.zip` 附件（**附件名建议用英文/数字/短横线**，避免部分镜像对中文 URL 转码出错）。
2. 在网页编辑根目录 `mods.json`，在 `"mods"` 数组里加一项：

```json
{
  "id": "my-mod-1",
  "name": "模组显示名",
  "file": "my-mod-1.zip",
  "versionText": "1.0",
  "size": 12345,
  "sha256": "可选，填了 App 会强制校验 SHA-256",
  "desc": "一句话说明这个模组的作用",
  "author": "作者名",
  "date": "2026-12-30"
}
```

- `id` 唯一标识（改同名模组时保持 id 不变可显示「有更新」）。
- `size` 和 `sha256` 由 App 用来校验下载完整性；`sha256` 留空字符串时只校验大小和 zip 可读性。
- 改完保存到 `main` 分支即可，**不需要重新发布 App**。App 端下拉刷新或重新进入「下载」页会拉取最新列表。
"""


def token() -> str:
    try:
        with open(TOKEN_PATH, encoding="utf-8") as f:
            return f.read().strip()
    except FileNotFoundError:
        sys.exit(f"缺少 token 文件：{TOKEN_PATH}")


def api(path: str, data=None, method=None, raw_body=None, content_type="application/json", base=API_BASE):
    if raw_body is not None:
        body = raw_body
    else:
        body = json.dumps(data, ensure_ascii=False).encode("utf-8") if data is not None else None
    req = urllib.request.Request(
        f"{base}{path}",
        data=body,
        method=method or ("POST" if body is not None else "GET"),
        headers={
            "Authorization": "Bearer " + token(),
            "Accept": "application/vnd.github+json",
            "Content-Type": content_type,
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "nte-cloud-mods-tool",
        },
    )
    with urllib.request.urlopen(req, timeout=120) as r:
        text = r.read().decode("utf-8")
        return json.loads(text) if text else None


def ensure_repo_and_release():
    try:
        api(f"/repos/{REPO}")
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        print(f"创建公开仓库 {REPO} …")
        api(
            "/user/repos",
            data={
                "name": "NTE-mods",
                "description": "异环模组管理器云端模组仓库（Release 存 zip + mods.json 索引）",
                "private": False,
                "auto_init": True,
            },
        )

    try:
        rel = api(f"/repos/{REPO}/releases/tags/{TAG}")
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        print(f"创建 Release 标签 {TAG} …")
        rel = api(
            f"/repos/{REPO}/releases",
            data={
                "tag_name": TAG,
                "target_commitish": "main",
                "name": "模组文件库（请勿直接删附件）",
                "body": "本 Release 存放全部云端模组 zip 附件，由 App 的「下载」页读取 mods.json 后下载。",
                "draft": False,
                "prerelease": True,
            },
        )
    return rel


def put_text_file(path_in_repo: str, content: str, message: str):
    sha = None
    try:
        info = api(f"/repos/{REPO}/contents/{path_in_repo}?ref=main")
        sha = info["sha"]
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
    payload = {
        "message": message,
        "content": base64.b64encode(content.encode("utf-8")).decode("ascii"),
        "branch": "main",
    }
    if sha:
        payload["sha"] = sha
    api(f"/repos/{REPO}/contents/{path_in_repo}", data=payload, method="PUT")


def load_catalog() -> dict:
    try:
        info = api(f"/repos/{REPO}/contents/mods.json?ref=main")
        raw = base64.b64decode(info["content"]).decode("utf-8")
        data = json.loads(raw)
        if isinstance(data, dict) and isinstance(data.get("mods"), list):
            return data
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
    return {"version": 1, "updatedAt": "", "mods": []}


def save_catalog(cat: dict, msg: str):
    cat["version"] = 1
    cat["updatedAt"] = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))).isoformat(timespec="seconds")
    text = json.dumps(cat, ensure_ascii=False, indent=2) + "\n"
    put_text_file("mods.json", text, msg)


def list_assets(rel_id: int) -> list:
    return api(f"/repos/{REPO}/releases/{rel_id}/assets?per_page=100") or []


def sha256_of(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def download_url(file_name: str) -> str:
    return f"https://github.com/{REPO}/releases/download/{TAG}/{urllib.parse.quote(file_name)}"


def fetch_bytes(url: str, timeout=25, accept="*/*") -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "nte-cloud-verify", "Accept": accept})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def verify_item(item: dict, verbose=True) -> bool:
    expected_sha = item.get("sha256", "").lower()
    expected_size = int(item.get("size") or 0)
    primary = item.get("url") or download_url(item["file"])
    urls = [("GitHub直连", primary)]
    for prefix in ("https://gh-proxy.com/", "https://ghproxy.net/"):
        urls.append((prefix, prefix + primary))
    ok_any = False
    for label, u in urls:
        t0 = time.time()
        try:
            b = fetch_bytes(u, timeout=20)
            dt = time.time() - t0
            sha_ok = (not expected_sha) or sha256_of(b).lower() == expected_sha
            size_ok = (expected_size <= 0) or len(b) == expected_size
            good = sha_ok and size_ok
            ok_any = ok_any or good
            if verbose:
                print(f"  [{'OK' if good else 'BAD'}] {label}: {len(b)}B {dt:.2f}s sha_ok={sha_ok} {u[:70]}…")
        except Exception as e:
            if verbose:
                print(f"  [FAIL] {label}: {type(e).__name__} {str(e)[:80]}")
    return ok_any


import time


def cmd_init():
    ensure_repo_and_release()
    put_text_file("README.md", README_MD, "docs: 添加云端模组仓库说明")
    print("仓库与 Release 初始化完成")


def cmd_add(args):
    zp = args.zip
    if not os.path.isfile(zp) or not zipfile.is_zipfile(zp):
        sys.exit(f"不是有效的 zip 文件：{zp}")
    with zipfile.ZipFile(zp) as z:
        members = []
        for info in z.infolist():
            if info.is_dir():
                continue
            leaf = info.filename.replace("\\", "/").rsplit("/", 1)[-1]
            if leaf.rsplit(".", 1)[-1].lower() in ("pak", "utoc", "ucas"):
                members.append(leaf.rsplit(".", 1)[0])
        if not members:
            sys.exit("压缩包里没有任何 .pak/.ucas/.utoc 模组文件，不能上传")

    data = open(zp, "rb").read()
    size = len(data)
    sha = sha256_of(data)
    default_stem = os.path.splitext(os.path.basename(zp))[0].strip()
    name = (args.name or default_stem).strip()
    ascii_stem = re.sub(r"[^a-z0-9-]+", "-", default_stem.lower()).strip("-")
    file_name = (args.file or "").strip()
    if not file_name:
        # 中文文件名自动使用哈希前缀生成英文附件名，避免镜像 URL 编码问题
        file_name = f"{ascii_stem or f'mod-{sha[:8]}'}.zip"
    if not re.match(r"^[A-Za-z0-9][A-Za-z0-9._-]*\.zip$", file_name):
        sys.exit(f"--file 请用纯英文/数字/短横线文件名（.zip 结尾）：{file_name}")
    mod_id = (args.id or file_name[:-4]).strip()
    if not re.match(r"^[A-Za-z0-9][A-Za-z0-9._-]*$", mod_id):
        sys.exit(f"--id 请用英文字母/数字/短横线：{mod_id}")

    rel = ensure_repo_and_release()
    put_text_file("README.md", README_MD, "docs: 更新仓库说明")
    rel_id = rel["id"]

    for a in list_assets(rel_id):
        if a["name"] == file_name:
            print(f"替换已有同名附件 {file_name} …")
            api(f"/repos/{REPO}/releases/assets/{a['id']}", method="DELETE")
    print(f"上传附件 {file_name}（{size} 字节）…")
    api(
        f"/repos/{REPO}/releases/{rel_id}/assets?name={urllib.parse.quote(file_name)}",
        raw_body=data,
        content_type="application/zip",
        base=UPLOAD_BASE,
    )

    cat = load_catalog()
    today = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))).strftime("%Y-%m-%d")
    entry = {
        "id": mod_id,
        "name": name,
        "file": file_name,
        "versionText": args.version or "1.0",
        "size": size,
        "sha256": sha,
        "desc": args.desc or " / ".join(dict.fromkeys(members))[:80],
        "author": args.author or "dox9999",
        "date": today,
        "url": download_url(file_name),
    }
    mods = cat["mods"]
    replaced = False
    for i, old in enumerate(mods):
        if old.get("id") == mod_id:
            entry["versionText"] = args.version or old.get("versionText", "1.0")
            if not args.desc and old.get("desc") and args.id:
                entry["desc"] = old["desc"]
            mods[i] = entry
            replaced = True
            break
    if not replaced:
        mods.append(entry)
    save_catalog(cat, f"chore: {'更新' if replaced else '上架'}模组 {name} ({file_name})")
    print(f"已写入 mods.json：id={mod_id} name={name} file={file_name} sha256={sha[:16]}…")
    print("开始验证各下载线路：")
    ok = verify_item(entry)
    print("验证结果:", "至少一条线路下载校验通过" if ok else "所有线路均未通过，请检查网络！")


def cmd_remove(args):
    cat = load_catalog()
    before = len(cat["mods"])
    target = [m for m in cat["mods"] if m.get("id") == args.id]
    cat["mods"] = [m for m in cat["mods"] if m.get("id") != args.id]
    if len(cat["mods"]) == before:
        print(f"未找到 id={args.id} 的模组")
        return
    if target:
        fn = target[0].get("file")
        rel = ensure_repo_and_release()
        for a in list_assets(rel["id"]):
            if a["name"] == fn:
                api(f"/repos/{REPO}/releases/assets/{a['id']}", method="DELETE")
                print(f"已删除附件 {fn}")
    save_catalog(cat, f"chore: 下架模组 {args.id}")
    print(f"已从 mods.json 移除 {args.id}")


def cmd_verify():
    cat = load_catalog()
    print(f"目录版本 updatedAt={cat.get('updatedAt')} 共 {len(cat['mods'])} 个模组")
    for m in cat["mods"]:
        print(f"== {m['name']} ({m['id']}) ==")
        verify_item(m)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("init")

    a = sub.add_parser("add")
    a.add_argument("zip")
    a.add_argument("--id", default="")
    a.add_argument("--name", default="")
    a.add_argument("--file", default="")
    a.add_argument("--version", default="")
    a.add_argument("--desc", default="")
    a.add_argument("--author", default="")

    r = sub.add_parser("remove")
    r.add_argument("id")
    sub.add_parser("verify")

    args = p.parse_args()
    if args.cmd == "init":
        cmd_init()
    elif args.cmd == "add":
        cmd_add(args)
    elif args.cmd == "remove":
        cmd_remove(args)
    elif args.cmd == "verify":
        cmd_verify()


if __name__ == "__main__":
    main()
