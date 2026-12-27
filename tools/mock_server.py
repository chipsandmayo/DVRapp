"""A stand-in for CameraDVR Server, for testing the app. It speaks the same protocol, with FFmpeg test pictures as cameras."""
import asyncio, datetime, hashlib, json, ssl, subprocess, sys
from aiohttp import web

TOKEN = "test-token"
SOURCE = "testsrc2=size={}:rate=15"


def error(status, text): return web.json_response({"error": text}, status=status)


@web.middleware
async def check(request, handler):
    if request.path not in ("/api/session", "/api/login") and request.headers.get("Authorization") != "Bearer " + TOKEN:
        return error(401, "Please sign in.")
    print(request.method, request.path_qs, flush=True)
    return await handler(request)


async def session(r): return web.json_response({"setup": False, "local": False, "server": "", "user": None})


async def login(r):
    body = await r.json()
    if body.get("password") != "annas password": return error(400, "Wrong name or password.")
    return web.json_response({"token": TOKEN})


async def logout(r): return web.Response(status=204)


async def status(r):
    def cam(id, name, **more): return {"id": id, "name": name, "dvr": "Home", "state": "live", "message": None, "recording": False, "armed": False, "moving": False, **more}
    return web.json_response({"user": {"id": "1", "name": "Anna", "admin": False, "recordings": True, "alerts": True}, "dvrs": 1,
                              "cameras": [cam("d.door", "Front door", recording=True), cam("d.garage", "Garage", armed=True),
                                          cam("d.shed", "Shed", state="error", message="The camera didn't answer in time.")]})


async def live(r):
    ws = web.WebSocketResponse()
    await ws.prepare(r)
    low, garage = r.query.get("low") == "true", r.match_info["key"] == "d.garage"
    hevc = garage and not low
    codec = ["-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "keyint=30:log-level=error"] if hevc else ["-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency", "-g", "30"]
    p = await asyncio.create_subprocess_exec("ffmpeg", "-loglevel", "error", "-re", "-f", "lavfi", "-i", SOURCE.format("640x360" if low else "1280x720"), *codec, "-pix_fmt", "yuv420p", "-f", "mp4",
                                             "-movflags", "+frag_every_frame+empty_moov+default_base_moof", "-flush_packets", "1", "pipe:1", stdout=subprocess.PIPE)
    try:
        await ws.send_str("hev1.1.6.L93.90" if hevc else "avc1.42C01F")
        held = b""
        burst = []
        while True:
            head = await p.stdout.readexactly(8)
            box = head + await p.stdout.readexactly(int.from_bytes(head[:4], "big") - 8)
            held += box
            if head[4:] == b"moov": await ws.send_bytes(held); held = b""
            elif head[4:] == b"mdat":
                # Like the server, start with everything since the last full picture in one message.
                if burst is not None:
                    burst.append(held)
                    if len(burst) == 20: await ws.send_bytes(b"".join(burst)); burst = None
                else: await ws.send_bytes(held)
                held = b""
    except (asyncio.IncompleteReadError, ConnectionError): pass
    finally:
        if p.returncode is None: p.kill()
    return ws


def now(): return datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)


async def alerts(r):
    """Something moves at the front door six seconds after a phone starts listening."""
    ws = web.WebSocketResponse()
    await ws.prepare(r)
    await ws.send_json({"newest": 7})
    async def later():
        await asyncio.sleep(6)
        if int(r.query.get("after", 7)) <= 7: await ws.send_json({"id": 8, "camera": "d.door", "name": "Front door", "at": (now() - datetime.timedelta(seconds=150)).isoformat().replace("+00:00", "Z")})
    task = asyncio.create_task(later())
    async for _ in ws: pass
    task.cancel()
    return ws


async def picture(r): return web.FileResponse("samples/alert.jpg")


async def recordings(r):
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    def clip(minutes):
        t = now - datetime.timedelta(minutes=minutes)
        return {"file": t.strftime("%Y-%m-%d_%H-%M-%SZ.mp4"), "start": t.isoformat().replace("+00:00", "Z"), "seconds": 60, "bytes": 1, "inProgress": False}
    return web.json_response([{"folder": "d.door", "name": "Front door", "dvr": "Home", "files": [clip(m) for m in (30, 20, 10, 3)]}])


async def recording(r): return web.FileResponse("samples/clip.mp4")


app = web.Application(middlewares=[check])
app.add_routes([web.get("/api/session", session), web.post("/api/login", login), web.post("/api/logout", logout), web.get("/api/status", status), web.get("/api/cameras/{key}/live", live),
                web.get("/api/alerts/live", alerts), web.get("/api/alerts/{id}/picture", picture), web.get("/api/recordings", recordings), web.get("/api/recordings/{key}/{file}", recording), web.get("/api/recordings/{key}/{file}/convert", recording)])
tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
tls.load_cert_chain("samples/cert.pem", "samples/key.pem")
web.run_app(app, port=8443, ssl_context=tls, print=None)
