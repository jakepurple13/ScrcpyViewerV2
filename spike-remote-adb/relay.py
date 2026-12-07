"""SPIKE desktop relay for remote ADB.

Phones dial in over WebSocket (ws://<host>:8765/phone?token=...), usually through a public tunnel such as
`cloudflared tunnel --url http://localhost:8765`. Desktop adb connects to 127.0.0.1:15555 (`adb connect`).
Each adb TCP connection is paired with one waiting phone WebSocket: the relay sends "open", then pipes bytes.

Run: python3 relay.py --token SECRET
"""
import argparse
import asyncio
import time

import websockets

waiting: asyncio.Queue = None  # phone WebSockets waiting for a desktop adb client
stats = {"up": 0, "down": 0}


async def phone_handler(ws, token):
    if f"token={token}" not in (ws.request.path or ""):
        await ws.close(code=4001, reason="bad token")
        return
    done = asyncio.get_running_loop().create_future()
    print(f"[relay] phone online from {ws.remote_address}", flush=True)
    await waiting.put((ws, done))
    await done  # held open until its adb session ends


async def adb_handler(reader, writer):
    peer = writer.get_extra_info("peername")
    print(f"[relay] adb client {peer} connected, pairing with a phone...", flush=True)
    ws = done = None
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        try:
            ws, done = await asyncio.wait_for(waiting.get(), deadline - time.monotonic())
        except asyncio.TimeoutError:
            break
        if ws.state.name == "OPEN":
            break
        done.set_result(None)
        ws = None
    if ws is None:
        print("[relay] no phone online; closing adb client", flush=True)
        writer.close()
        return
    await ws.send("open")
    print("[relay] session open", flush=True)

    async def adb_to_phone():
        while data := await reader.read(65536):
            stats["up"] += len(data)
            await ws.send(data)

    async def phone_to_adb():
        async for msg in ws:
            if isinstance(msg, bytes):
                stats["down"] += len(msg)
                writer.write(msg)
                await writer.drain()

    tasks = [asyncio.create_task(adb_to_phone()), asyncio.create_task(phone_to_adb())]
    await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
    for t in tasks:
        t.cancel()
    writer.close()
    await ws.close()
    if not done.done():
        done.set_result(None)
    print(f"[relay] session closed (up {stats['up']} B, down {stats['down']} B total)", flush=True)


async def main():
    global waiting
    p = argparse.ArgumentParser()
    p.add_argument("--token", required=True)
    p.add_argument("--ws-port", type=int, default=8765)
    p.add_argument("--adb-port", type=int, default=15555)
    args = p.parse_args()
    waiting = asyncio.Queue()
    async with websockets.serve(lambda ws: phone_handler(ws, args.token), "127.0.0.1", args.ws_port,
                                max_size=None, ping_interval=20, compression=None):
        server = await asyncio.start_server(adb_handler, "127.0.0.1", args.adb_port)
        print(f"[relay] ws :{args.ws_port}  adb :{args.adb_port}", flush=True)
        async with server:
            await server.serve_forever()


asyncio.run(main())
