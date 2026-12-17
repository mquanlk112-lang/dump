#!/usr/bin/env python3
"""Test từng provider riêng rồi test gộp 3-trong-1 qua API dùng chung.

Chạy:  python3 server/scripts/test-platforms.py           (chỉ provider riêng, nhanh)
       python3 server/scripts/test-platforms.py --merged  (thêm tạo job thật YT/TikTok/MP3 tới khi xong)

Biến môi trường: DUB_BASE (mặc định http://127.0.0.1:3000).
"""
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

BASE = (sys.argv[sys.argv.index("--base") + 1] if "--base" in sys.argv else
        __import__("os").environ.get("DUB_BASE", "http://127.0.0.1:3000")).rstrip("/")
MERGED = "--merged" in sys.argv
TMP = Path(os.environ.get("DUB_TEST_TMP", str(Path(tempfile.gettempdir()) / "youtube-dub-platform-test")))
results = []


def record(name, ok, detail=""):
    results.append((name, ok))
    print(f"{'PASS' if ok else 'FAIL'}  {name}" + (f"  | {detail}" if detail else ""), flush=True)


def call(method, path, body=None, timeout=120):
    data = json.dumps(body).encode() if body is not None else None
    headers = {"Content-Type": "application/json"} if data else {}
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode() or "{}")
    except urllib.error.HTTPError as ex:
        raw = ex.read().decode()
        try:
            return ex.code, json.loads(raw or "{}")
        except Exception:
            return ex.code, {"error": raw[:200]}


def poll_job(job_id, timeout_s=600):
    """Chờ job tới khi mọi chunk xong; trả (ok, mô tả)."""
    deadline = time.time() + timeout_s
    last = ""
    while time.time() < deadline:
        status, data = call("GET", f"/api/jobs/{job_id}", timeout=30)
        job = data.get("job") or {}
        chunks = job.get("chunks") or []
        done = sum(1 for c in chunks if c.get("status") == "done")
        last = f"status={job.get('status')} chunks={done}/{len(chunks)} msg={job.get('analysisMessage') or ''}"
        if job.get("status") == "error":
            return False, f"job lỗi: {job.get('error') or last}"
        if chunks and done == len(chunks):
            return True, last
        if job.get("status") == "done":
            return True, last
        time.sleep(3)
    return False, f"hết thời gian chờ: {last}"


def job_id_of(data):
    return ((data.get("job") or {}).get("id") or "")


def main():
    TMP.mkdir(parents=True, exist_ok=True)

    # --- Danh sách provider -------------------------------------------------
    status, data = call("GET", "/api/platforms")
    ids = [p["id"] for p in data.get("platforms", [])]
    record("GET /api/platforms", status == 200 and ids == ["youtube", "tiktok", "facebook", "upload", "generic"], str(ids))

    # --- Provider YouTube riêng --------------------------------------------
    status, data = call("POST", "/api/platforms/youtube/resolve", {
        "title": "Victor 1000 IQ 😂 PUBG MOBILE FUNNY MOMENTS 🤣",
        "artist": "PHOENIX GAMING", "duration": 795, "source": "youtube",
    })
    record("youtube/resolve theo tên", status == 200 and data.get("videoId") == "XCwI2lZvRQY",
           f"-> {data.get('videoId')} score={data.get('score')}")

    status, data = call("POST", "/api/platforms/youtube/info", {
        "url": "https://www.youtube.com/watch?v=Xeo5bOP7PFc",
    })
    record("youtube/info link trực tiếp", status == 200 and data.get("id") == "Xeo5bOP7PFc" and float(data.get("duration") or 0) > 300,
           f"title={(data.get('title') or '')[:50]!r} dur={data.get('duration')}")

    # --- Provider TikTok riêng ----------------------------------------------
    # Link www.tiktok.com/video/<id> bị TikTok trả 404 khi gọi yt-dlp thô;
    # provider phải tự chuẩn hoá về m.tiktok.com/v/<id>.html rồi mới lấy info.
    status, data = call("POST", "/api/platforms/tiktok/info", {
        "url": "https://www.tiktok.com/video/7106594312292453675",
    })
    record("tiktok/info chuẩn hoá www->m.tiktok", status == 200 and data.get("id") == "tiktok-7106594312292453675"
           and data.get("url", "").startswith("https://m.tiktok.com/v/"),
           f"url={data.get('url')} title={(data.get('title') or '')[:40]!r} dur={data.get('duration')} err={data.get('error')}")

    status, data = call("POST", "/api/platforms/tiktok/resolve", {
        "title": "how many frogs did you find?", "artist": "tiktok",
        "duration": 24, "source": "tiktok", "mediaId": "7106594312292453675",
    })
    record("tiktok/resolve bằng media ID", status == 200 and data.get("url") == "https://m.tiktok.com/v/7106594312292453675.html",
           f"-> {data.get('url')}")

    # Ground-truth: lấy video mới nhất có duration từ trang @tiktok bằng yt-dlp ở máy test,
    # rồi chỉ đưa metadata (title/artist/duration) cho server dò lại như app bong bóng làm.
    truth = None
    for attempt in range(2):
        try:
            out = subprocess.run(
                ["yt-dlp", "--no-warnings", "--no-progress", "--flat-playlist", "--playlist-end", "10",
                 "--js-runtimes", "node", "--dump-single-json", "https://www.tiktok.com/@tiktok"],
                capture_output=True, text=True, timeout=180)
            if out.returncode != 0:
                raise RuntimeError((out.stderr or out.stdout or "").strip()[-160:])
            doc = json.loads(out.stdout)
            for entry in (doc or {}).get("entries") or []:
                if entry.get("id") and entry.get("duration"):
                    truth = entry
                    break
            if truth:
                break
        except Exception as ex:  # noqa: BLE001
            print(f"   (lần {attempt + 1} không lấy được ground-truth @tiktok: {ex})")
    if not truth:
        # TikTok thỉnh thoảng chặn trang tác giả khi chạy ngoài server; fallback lấy
        # metadata trực tiếp của video mẫu để vẫn kiểm tra được nhánh resolve theo tên.
        status, info = call("POST", "/api/platforms/tiktok/info", {
            "url": "https://www.tiktok.com/@tiktok/video/7717801318034787615",
        }, timeout=180)
        if status == 200 and info.get("id"):
            truth = {
                "id": str(info["id"]).replace("tiktok-", ""),
                "title": info.get("title") or "",
                "duration": info.get("duration"),
            }
            print(f"   (dùng metadata trực tiếp làm ground-truth: {truth['id']})")
    if truth:
        status, data = call("POST", "/api/platforms/tiktok/resolve", {
            "title": truth.get("title") or "", "artist": "tiktok",
            "duration": truth.get("duration"), "source": "tiktok",
        }, timeout=180)
        want = f"https://m.tiktok.com/v/{truth['id']}.html"
        record("tiktok/resolve qua trang tác giả + thời lượng",
               status == 200 and data.get("url") == want,
               f"want={truth['id']} got={data.get('url')} err={data.get('error')}")
    else:
        record("tiktok/resolve qua trang tác giả + thời lượng", False, "thiếu ground-truth")

    # --- Provider Facebook riêng (trung thực về giới hạn) --------------------
    status, data = call("POST", "/api/platforms/facebook/resolve", {
        "title": "Some facebook video", "artist": "Someone", "duration": 60, "source": "facebook",
    })
    record("facebook/resolve không media -> 422 hướng dẫn", status == 422 and "Chia sẻ" in (data.get("error") or ""),
           f"HTTP {status}: {(data.get('error') or '')[:80]}")

    # --- Provider Upload (MP3) riêng -----------------------------------------
    mp3 = TMP / "english-sample.mp3"
    if not mp3.exists():
        text = ("Hello everyone. Welcome to our channel. Today we are going to talk about "
                "how to cook a delicious meal at home. First, wash your hands and prepare all the ingredients. "
                "Then heat the pan and add a little oil. Cooking is fun when you do it with your family and friends.")
        subprocess.run(["edge-tts", "--voice", "en-US-AriaNeural", "--text", text,
                        "--write-media", str(mp3)], check=True, capture_output=True, timeout=120)
    up = subprocess.run(
        ["curl", "-sS", "-m", "180", "-X", "POST", "-F", f"file=@{mp3}",
         "-F", "voice=female", "-F", "rate=1", BASE + "/api/jobs/upload"],
        capture_output=True, text=True, timeout=240)
    try:
        up_data = json.loads(up.stdout)
    except Exception:
        up_data = {"error": up.stdout[:200]}
    up_id = job_id_of(up_data)
    if up_id:
        ok, detail = poll_job(up_id, timeout_s=420)
        record("upload MP3 -> lồng tiếng xong", ok, detail)
    else:
        record("upload MP3 -> lồng tiếng xong", False, f"không tạo được job: {str(up_data)[:200]}")

    if not MERGED:
        print("\n(Bỏ qua phần gộp vì thiếu --merged. Chạy lại với --merged để test job thật YouTube/TikTok.)")
    else:
        # --- Gộp 3-trong-1: TikTok bằng link www (provider tự chuẩn hoá) -----
        # Mẫu này có người nói thật; video nhạc thuần sẽ bị Whisper báo không có lời (đúng bản chất).
        status, data = call("POST", "/api/jobs", {
            "url": "https://www.tiktok.com/@tiktok/video/7717801318034787615", "voice": "female", "rate": 1,
        }, timeout=300)
        tid = job_id_of(data)
        if tid:
            ok, detail = poll_job(tid, timeout_s=600)
            record("[gộp] POST /api/jobs TikTok -> xong", ok, detail)
        else:
            record("[gộp] POST /api/jobs TikTok -> xong", False, f"HTTP {status}: {str(data)[:200]}")

        # --- Gộp 3-trong-1: YouTube bằng link --------------------------------
        status, data = call("POST", "/api/jobs", {
            "url": "https://www.youtube.com/watch?v=Xeo5bOP7PFc", "voice": "female", "rate": 1,
        }, timeout=300)
        yid = job_id_of(data)
        if yid:
            ok, detail = poll_job(yid, timeout_s=900)
            record("[gộp] POST /api/jobs YouTube -> xong", ok, detail)
        else:
            record("[gộp] POST /api/jobs YouTube -> xong", False, f"HTTP {status}: {str(data)[:200]}")

    passed = sum(1 for _, ok in results if ok)
    print(f"\nKết quả: {passed}/{len(results)} PASS")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
