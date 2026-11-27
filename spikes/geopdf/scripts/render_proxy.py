"""Desktop PROXY for android.graphics.pdf.PdfRenderer render cost (spike R-2, step 3).

PdfRenderer is a thin wrapper over the PDFium copy in AOSP (external/pdfium):
Page.render(bitmap, clip, matrix, mode) -> FPDF_RenderPageBitmapWithMatrix into an ARGB_8888
bitmap. pypdfium2 drives the same library (different build/version, x86_64 glibc, no Android
heap rules), rendering a clipped region into a 4-byte-per-pixel bitmap. Numbers are indicative
only; the on-device measurement is a T3 gate.

Usage: python3 -I render_proxy.py <pdf> [<pdf> ...]
Each scenario runs in a fresh subprocess so peak RSS (VmHWM) is per scenario.
"""
import json
import os
import subprocess
import sys
import time

DPI = 300
TILE = 512


def vm(key):
    with open("/proc/self/status") as f:
        for line in f:
            if line.startswith(key + ":"):
                return int(line.split()[1]) / 1024.0  # MiB
    return float("nan")


def reset_hwm():
    # Writing "5" to clear_refs resets VmHWM (Linux >= 4.0); ignore if not permitted.
    try:
        with open("/proc/self/clear_refs", "w") as f:
            f.write("5")
    except OSError:
        pass


def one(path, scenario):
    import pypdfium2 as pdfium

    t0 = time.perf_counter()
    pdf = pdfium.PdfDocument(path)
    page = pdf[0]
    w, h = page.get_size()  # points
    t_open = time.perf_counter() - t0
    reset_hwm()
    base = vm("VmRSS")
    s = DPI / 72.0
    out = {"file": os.path.basename(path), "scenario": scenario, "page_pt": [round(w, 1), round(h, 1)],
           "page_px_at_300dpi": [round(w * s), round(h * s)], "open_s": round(t_open, 3)}

    def render(scale, l=0.0, b=0.0, r=0.0, t=0.0):
        bm = page.render(scale=scale, crop=(l, b, r, t), prefer_bgrx=True, may_draw_forms=False)
        px = bm.width * bm.height
        bm.close()
        return px

    if scenario == "overview":  # whole page fitted into 2048 px (zoomed-out view)
        sc = 2048.0 / max(w, h)
        t1 = time.perf_counter(); px = render(sc); out["ms"] = round((time.perf_counter() - t1) * 1000)
        out["bitmap_px"] = px
    elif scenario == "full300":  # whole page at 300 dpi in ONE bitmap (what we must avoid)
        t1 = time.perf_counter(); px = render(s); out["ms"] = round((time.perf_counter() - t1) * 1000)
        out["bitmap_px"] = px
    elif scenario.startswith("tiles"):  # 512x512 tiles at <dpi> from a 6x6 grid spread over the page
        s = int(scenario[5:]) / 72.0
        tile_pt = TILE / s
        times = []
        for gy in range(6):
            for gx in range(6):
                x0 = (w - tile_pt) * gx / 5.0
                y0 = (h - tile_pt) * gy / 5.0
                t1 = time.perf_counter()
                render(s, l=x0, b=y0, r=w - x0 - tile_pt, t=h - y0 - tile_pt)
                times.append((time.perf_counter() - t1) * 1000)
        times.sort()
        out["tiles"] = len(times)
        out["tile_ms_median"] = round(times[len(times) // 2])
        out["tile_ms_max"] = round(times[-1])
        out["tile_ms_total"] = round(sum(times))
    out["rss_base_mib"] = round(base, 1)
    out["peak_rss_mib"] = round(vm("VmHWM"), 1)
    out["peak_minus_base_mib"] = round(vm("VmHWM") - base, 1)
    page.close(); pdf.close()
    print(json.dumps(out))


def main():
    if len(sys.argv) > 2 and sys.argv[1] == "--one":
        one(sys.argv[2], sys.argv[3]); return
    import pypdfium2 as pdfium
    print(f"# pypdfium2 {pdfium.V_PYPDFIUM2}, PDFium {pdfium.V_LIBPDFIUM}")
    for path in sys.argv[1:]:
        if not os.path.exists(path):
            print(f"# skip missing {path}"); continue
        for sc in ("overview", "tiles75", "tiles150", "tiles300", "full300"):
            r = subprocess.run([sys.executable, "-I", os.path.abspath(__file__), "--one", path, sc],
                               capture_output=True, text=True)
            print(r.stdout.strip() or ("# FAILED " + sc + ": " + r.stderr.strip()[-300:]))


if __name__ == "__main__":
    main()
