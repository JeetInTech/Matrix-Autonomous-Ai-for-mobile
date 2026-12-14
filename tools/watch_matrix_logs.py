import ctypes
import socket
import threading
import datetime
import os

TCP_PORT = 9876
UDP_PORT = 9877
LOG_FILE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "matrix_live_session.log")

def bring_console_to_front():
    try:
        kernel32 = ctypes.windll.kernel32
        user32 = ctypes.windll.user32
        hwnd = kernel32.GetConsoleWindow()
        if hwnd:
            user32.ShowWindow(hwnd, 9)  # SW_RESTORE
            user32.SetForegroundWindow(hwnd)
    except Exception:
        pass

def udp_discovery_responder():
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("0.0.0.0", UDP_PORT))
    while True:
        try:
            data, addr = sock.recvfrom(1024)
            if data.strip() == b"MATRIX_DISCOVER":
                sock.sendto(f"MATRIX_PC_READY:{TCP_PORT}".encode("utf-8"), addr)
        except Exception:
            pass

def get_local_ips():
    ips = set()
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127.") and not ip.startswith("169.254."):
                ips.add(ip)
    except Exception:
        pass
    return sorted(ips)

def handle_client(conn, addr):
    bring_console_to_front()
    banner = f"\n[{datetime.datetime.now().strftime('%H:%M:%S')}] >>> PHONE CONNECTED FROM {addr[0]}:{addr[1]} <<<\n"
    print(banner, flush=True)
    with open(LOG_FILE, "a", encoding="utf-8") as lf:
        lf.write(banner)
    try:
        buf = b""
        while True:
            chunk = conn.recv(4096)
            if not chunk:
                break
            buf += chunk
            while b"\n" in buf:
                line_bytes, buf = buf.split(b"\n", 1)
                line = line_bytes.decode("utf-8", errors="replace").rstrip("\r")
                if line:
                    print(line, flush=True)
                    with open(LOG_FILE, "a", encoding="utf-8") as lf:
                        lf.write(line + "\n")
    except Exception as e:
        print(f"[Disconnected: {e}]", flush=True)
    finally:
        conn.close()

def main():
    os.system("title Matrix Live Phone Logs (Wi-Fi)")
    threading.Thread(target=udp_discovery_responder, daemon=True).start()
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", TCP_PORT))
    srv.listen(5)

    ips = get_local_ips()
    print("=" * 64)
    print(" MATRIX REAL-TIME PHONE LOG LISTENER (Wi-Fi / Hotspot)")
    print(f" Listening on TCP :{TCP_PORT} and UDP discovery :{UDP_PORT}")
    if ips:
        print(" PC IPv4(s):", ", ".join(ips))
    print(f" Saving copy to: {LOG_FILE}")
    print(" Minimize this window — it pops to front when Matrix connects.")
    print("=" * 64, flush=True)

    while True:
        conn, addr = srv.accept()
        threading.Thread(target=handle_client, args=(conn, addr), daemon=True).start()

if __name__ == "__main__":
    main()
