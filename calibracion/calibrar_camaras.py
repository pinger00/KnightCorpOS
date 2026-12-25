"""Calibración de las cámaras del P30 Pro de pruebas tal como las entrega PrexPilot (doble cámara).
Fotos: /sdcard/Download/prexpilot/calibracion-camaras/ (NNNNNNNN.jpg = principal 1280x720,
NNNNNNNN_amplia.jpg = gran angular 640x480) con el tablero_9x6.png en pantalla, moviendo el móvil.
Uso: python calibrar_camaras.py CARPETA
Da focal, centro y distorsión de cada cámara (modelo normal y ojo de pez) y su error, para
comparar con lo que usa PrexPilot (910 px principal, ~228 px gran angular, sin distorsión)."""
import glob, json, sys
import cv2, numpy as np

PATTERN = (9, 6)
OBJ = np.zeros((PATTERN[0] * PATTERN[1], 3), np.float32)
OBJ[:, :2] = np.mgrid[0:PATTERN[0], 0:PATTERN[1]].T.reshape(-1, 2)


def corners(files):
    pts, size, used = [], None, []
    for f in files:
        g = cv2.imread(f, cv2.IMREAD_GRAYSCALE)
        if g is None: continue
        size = g.shape[::-1]
        ok, c = cv2.findChessboardCorners(g, PATTERN, cv2.CALIB_CB_ADAPTIVE_THRESH | cv2.CALIB_CB_NORMALIZE_IMAGE)
        if not ok: continue
        c = cv2.cornerSubPix(g, c, (5, 5), (-1, -1), (cv2.TERM_CRITERIA_EPS + cv2.TERM_CRITERIA_MAX_ITER, 50, 1e-3))
        pts.append(c); used.append(f)
    return pts, size, used


def calibrate(name, files, nominal_f):
    pts, size, used = corners(files)
    out = {'camara': name, 'fotos': len(files), 'tablero_detectado': len(pts), 'tamano': size}
    if len(pts) < 8:
        out['error'] = 'pocas fotos con el tablero detectado (hacen falta 8 o más, mejor 20)'
        return out
    objs = [OBJ] * len(pts)
    rms, K, D, _, _ = cv2.calibrateCamera(objs, pts, size, None, None)
    out['normal'] = {'rms_px': round(rms, 3), 'fx': round(K[0, 0], 1), 'fy': round(K[1, 1], 1),
                     'cx': round(K[0, 2], 1), 'cy': round(K[1, 2], 1), 'dist_k1_k2_p1_p2_k3': [round(x, 4) for x in D.ravel()]}
    # Flexible distortion (rational model) and the lens profile: is the image rectilinear (r = f·tanθ, what a
    # corrected image looks like) or fisheye-like (r = f·θ, closer to comma's wide camera, which openpilot feeds
    # without undistortion)? Radius in pixels for rays at angle θ from the axis, with the fitted model.
    rmsr, Kr, Dr, _, _ = cv2.calibrateCamera(objs, pts, size, None, None, flags=cv2.CALIB_RATIONAL_MODEL)
    out['racional'] = {'rms_px': round(rmsr, 3), 'fx': round(Kr[0, 0], 1), 'dist': [round(x, 4) for x in Dr.ravel()[:8]]}
    f = Kr[0, 0]; maxang = np.degrees(np.arctan(size[0] / 2 / f))
    prof = []
    for ang in [10, 20, 30, 40, 50]:
        if ang > maxang + 5: break
        th = np.radians(ang)
        ray = np.array([[[np.tan(th), 0, 1.0]]], np.float64)
        img, _ = cv2.projectPoints(ray, np.zeros(3), np.zeros(3), Kr, Dr)
        r = abs(img[0, 0, 0] - Kr[0, 2])
        prof.append({'angulo': ang, 'radio_px': round(r, 1), 'recta_f_tan': round(f * np.tan(th), 1), 'ojo_pez_f_theta': round(f * th, 1)})
    out['perfil_objetivo'] = prof
    fx = out['normal']['fx']
    out['campo_horizontal_grados'] = round(2 * np.degrees(np.arctan(size[0] / 2 / fx)), 1)
    out['prexpilot_usa_f'] = nominal_f
    out['diferencia_focal_pct'] = round(100 * (fx - nominal_f) / nominal_f, 1)
    # Distortion size at the image edge with the normal model (pixels moved at the corner)
    w, h = size
    edge = np.array([[[w - 1, h / 2]], [[w - 1, h - 1]]], np.float32)
    und = cv2.undistortPoints(edge, K, D, P=K)
    out['desplazamiento_borde_px'] = [round(float(np.linalg.norm(und[i, 0] - edge[i, 0])), 1) for i in range(2)]
    return out


def main(folder):
    allj = sorted(glob.glob(folder + '/*.jpg'))
    main_f = [f for f in allj if not f.endswith('_amplia.jpg')]
    wide_f = [f for f in allj if f.endswith('_amplia.jpg')]
    res = [calibrate('principal', main_f, 910.0), calibrate('gran_angular', wide_f, 227.9)]
    json.dump(res, open(folder + '/calibracion.json', 'w'), indent=1, ensure_ascii=False)
    print(json.dumps(res, indent=1, ensure_ascii=False))


if __name__ == '__main__':
    main(sys.argv[1])
