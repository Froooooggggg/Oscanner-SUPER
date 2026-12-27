"""One-page PP-OCRv5 worker. Read JPEG on stdin, emit normalized upright line boxes."""
import base64
import json
import sys
from pathlib import Path

import cv2 as cv
import numpy as np
import onnxruntime as ort

assets = Path(__file__).resolve().parents[1] / "core/ocr/src/main/assets/paddle"
alphabet = [""] + (assets / "rec_zh_dict.txt").read_text(encoding="utf8").splitlines() + [" "]
options = ort.SessionOptions()
options.intra_op_num_threads = 4
options.log_severity_level = 3
cv.setNumThreads(2)


def model(name):
    return ort.InferenceSession(str(assets / name), options, providers=["CPUExecutionProvider"])


def run(net, pixels):
    tensor = np.ascontiguousarray(pixels.transpose(2, 0, 1)[None], dtype=np.float32)
    return net.run(None, {net.get_inputs()[0].name: tensor})[0]


def detect(image, net):
    h, w = image.shape[:2]
    scale = min(1600 / max(h, w), 2)
    width, height = (max(32, round(v * scale / 32) * 32) for v in (w, h))
    small = cv.resize(image, (width, height)).astype(np.float32) / 255
    prob = run(net, (small - [.485, .456, .406]) / [.229, .224, .225]).squeeze()
    mask = (prob > .3).astype(np.uint8)
    contours = cv.findContours(mask, cv.RETR_EXTERNAL, cv.CHAIN_APPROX_SIMPLE)[0]
    boxes = []
    for c in sorted(contours, key=cv.contourArea, reverse=True)[:400]:
        center, (a, b), angle = cv.minAreaRect(c)
        if min(a, b) < 3 or max(a, b) < 7:
            continue
        pad = 1.45 * a * b / (a + b)
        points = cv.boxPoints((center, (a + pad, b + pad), angle))
        points *= [w / width, h / height]
        boxes.append(points)
    return boxes


def read_line(image, points, net):
    # Rectify each line independently so long, sloped lines don't include their neighbors.
    left, right = np.split(points[np.argsort(points[:, 0])], 2)
    tl, bl = left[np.argsort(left[:, 1])]
    tr, br = right[np.argsort(right[:, 1])]
    aspect = np.linalg.norm(tr - tl) / max(1, np.linalg.norm(bl - tl))
    width = int(np.clip(round(48 * aspect), 16, 1600))
    transform = cv.getPerspectiveTransform(np.float32([tl, tr, br, bl]),
        np.float32([[0, 0], [width, 0], [width, 48], [0, 48]]))
    crop = cv.warpPerspective(image, transform, (width, 48), borderMode=cv.BORDER_REPLICATE)
    scores = run(net, crop.astype(np.float32) / 127.5 - 1)[0]
    ids = scores.argmax(axis=1)
    keep = (ids != 0) & (ids != np.r_[-1, ids[:-1]]) & (ids < len(alphabet))
    text = "".join(alphabet[i] for i in ids[keep]).strip()
    return text, float(scores.max(axis=1)[keep].mean()) if text else 0.


def oriented(image, boxes, turns):
    h, w = image.shape[:2]
    for _ in range(turns):
        boxes = [np.column_stack((h - p[:, 1], p[:, 0])) for p in boxes]
        h, w = w, h
    return np.ascontiguousarray(np.rot90(image, -turns)), boxes


def clean_diagram(crop):
    # Only lift faint background on mostly white line drawings. Preserve dark strokes.
    gray = cv.cvtColor(crop, cv.COLOR_BGR2GRAY)
    if np.mean(gray > 222) < .68 or np.mean(np.ptp(crop, axis=2) > 45) > .025:
        return crop
    lift = np.clip((gray.astype(np.float32)-175)/48, 0, 1)[:, :, None]
    return (crop + (255-crop)*lift).astype(np.uint8)


def table_chars(crop):
    # Same ink-band estimator as Android TableScale. Ignore dividers and thin rule lines.
    width = crop.shape[1]
    density = (crop[:, :, 1] < 155).sum(axis=1)
    floor = int(np.sort(density)[len(density)//8]) + max(3, width//100)
    first = last = -1
    bands = []
    for y, ink in enumerate([*density, width]):
        if floor <= ink <= width//2:
            if first < 0:
                first = y
            last = y
        elif first >= 0 and (y-last > 1 or ink > width//2):
            height = last-first+1
            if max(4, width//110) <= height <= width//5:
                bands.append(height)
            first = -1
    return width / sorted(bands)[len(bands)//2] if len(bands) >= 3 else None


def document_blocks(view, clean=False):
    root = Path(__file__).resolve().parents[1] / "private/rebuild"
    labels = json.loads((root / "config.json").read_text(encoding="utf8"))["label_list"]
    net = ort.InferenceSession(str(root / "layout.onnx"), sess_options=options, providers=["CPUExecutionProvider"])
    h, w = view.shape[:2]
    image = cv.resize(view, (800, 800), interpolation=cv.INTER_CUBIC)
    rgb = cv.cvtColor(image, cv.COLOR_BGR2RGB).astype(np.float32) / 255
    boxes = net.run([net.get_outputs()[0].name], {
        "im_shape": np.array([[800, 800]], np.float32),
        "image": rgb.transpose(2, 0, 1)[None],
        "scale_factor": np.array([[800/h, 800/w]], np.float32),
    })[0]
    blocks = []
    for tag, score, x, y, r, b, order in sorted(boxes, key=lambda row: row[6]):
        if score < .5 or not 0 <= tag < len(labels):
            continue
        x, y = max(0, int(x)), max(0, int(y))
        r, b = min(w, int(r)+1), min(h, int(b)+1)
        if r <= x or b <= y:
            continue
        kind = labels[int(tag)]
        block = dict(kind=kind, box=[x/w, y/h, r/w, b/h], order=int(order), score=float(score))
        if kind in {"chart", "image", "table", "seal", "algorithm"}:
            crop = view[y:b,x:r]
            if kind == "table":
                block["chars"] = table_chars(crop)
                block["aspect"] = (r-x)/(b-y)
            if clean and kind in {"image", "chart"}:
                crop = clean_diagram(crop)
            block["jpeg"] = base64.b64encode(cv.imencode(".jpg", crop, [cv.IMWRITE_JPEG_QUALITY, 95])[1]).decode()
        blocks.append(block)
    return blocks


def mask_visuals(view, blocks):
    """Crop assets first. Both OCR paths then see the same whitespace."""
    h, w = view.shape[:2]
    masked = None
    for block in blocks:
        if "jpeg" not in block or block["kind"] not in ("table", "image", "chart"):
            continue
        x, y, r, b = block["box"]
        if block["kind"] != "table" and (r-x)*(b-y) > .65:
            continue  # a photograph misclassified as one large figure
        if masked is None:
            masked = view.copy()
        masked[round(y*h):round(b*h), round(x*w):round(r*w)] = 255
    return masked


def locate(raw):
    image = cv.imdecode(np.frombuffer(raw, np.uint8), cv.IMREAD_COLOR | cv.IMREAD_IGNORE_ORIENTATION)
    boxes = detect(image, model("det.onnx"))
    net = model("rec_zh.onnx")
    sample = sorted(boxes, key=lambda p: max(np.ptp(p, axis=0)), reverse=True)[:6]
    scores = []
    for turn in range(4):
        view, candidates = oriented(image, sample, turn)
        score = 0
        for p in candidates:
            w, h = np.ptp(p, axis=0)
            if w > 1.6 * h:
                text, confidence = read_line(view, p, net)
                score += min(len(text), 16) * confidence ** 2
        scores.append(score)
    turn = int(np.argmax(scores))
    if scores[turn] < max(5, 1.28 * scores[0]):
        turn = 0
    view, boxes = oriented(image, boxes, turn)
    h, w = view.shape[:2]
    rebuilding = "--rebuild" in sys.argv
    blocks = document_blocks(view, "--clean" in sys.argv) if rebuilding else []
    masked = mask_visuals(view, blocks)
    if masked is not None:
        view = masked
        boxes = detect(view, model("det.onnx"))
    rows = []
    for p in boxes:
        text, confidence = read_line(view, p, net)
        if not text or confidence < .35:
            continue
        x, y = np.maximum(p.min(axis=0) / [w, h], 0)
        r, b = np.minimum(p.max(axis=0) / [w, h], 1)
        if r > x and b > y:
            rows.append([text, float(x), float(y), float(r), float(b), min(confidence, 1.)])
    result = dict(turn=90 * turn, rows=sorted(rows, key=lambda row: (row[2], row[1])))
    if rebuilding:
        result["blocks"] = blocks
    if masked is not None:
        result["masked"] = True
    if turn or masked is not None:
        result["jpeg"] = base64.b64encode(cv.imencode(".jpg", view, [cv.IMWRITE_JPEG_QUALITY, 95])[1]).decode()
    return result


if __name__ == "__main__":
    data = sys.stdin.buffer.read()
    if "--split" in sys.argv:
        image = cv.imdecode(np.frombuffer(data, np.uint8), cv.IMREAD_COLOR | cv.IMREAD_IGNORE_ORIENTATION)
        cut = round(image.shape[0]*float(sys.argv[-1]))
        print(json.dumps([base64.b64encode(cv.imencode(".jpg", part)[1]).decode()
                          for part in (image[:cut], image[cut:])]))
    else:
        print(json.dumps(locate(data), ensure_ascii=True))
