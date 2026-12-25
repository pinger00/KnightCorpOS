# Batería de 50 búsquedas variadas (no las del conductor) contra los mapas reales: .venv/bin/python
# tools/bateria_lugares.py Mide si la búsqueda encuentra cosas por sí misma; no se ajusta a ninguna consulta
# concreta.
import sys,time; sys.path.insert(0,'.')
from dotenv import load_dotenv; load_dotenv('.env')
from app import prex_places as p
Q = ["veterinario","matrona","ferretería cerca","peluquería","gasolinera más cercana","cajero automático","parque infantil",
     "taller mecánico","farmacia de guardia","biblioteca","polideportivo","piscina","comisaría","guardia civil","ayuntamiento",
     "estación de tren","parada de autobús","aparcamiento","lavado de coches","ITV","concesionario Tesla","supercargador Tesla",
     "panadería","carnicería","frutería","estanco","floristería","óptica","dentista","fisioterapeuta","gimnasio","iglesia",
     "cementerio","colegio","guardería","hotel","camping","museo","castillo","mirador","playa","pizzería","sushi","hamburguesería",
     "Mercadona","Lidl","Decathlon","IKEA","Leroy Merlin","bar con terraza"]
bad=0
for q in Q:
    t=time.time()
    try:
        r=p.search_places(q); s=r.get("sitios") or []
        top=s[0]["nombre"][:38] if s else "—"; d=p._distance_said(s[0]) if s else ""
        print(f"{q:24} | {top:38} | {d[:34]:34} | {time.time()-t:4.1f}s")
        bad += not s
    except Exception as e:
        print(f"{q:24} | ERROR {type(e).__name__}: {str(e)[:60]}"); bad+=1
print("sin resultado:", bad, "de", len(Q))

# Nombres ambiguos, horarios, y corte del mapa propio (respaldo público).
import os
EXTRA = ["farmacia abierta", "restaurante abierto", "supermercado abierto", "la Creu", "Can Sunyol", "Sant Joan",
         "restaurante Can Pineda en Barcelona", "hospital"]
ext = 0
for q in EXTRA:
    t = time.time(); r = p.search_places(q); s = r.get("sitios") or []
    ext += r.get("consulta_externa", False)
    print(f"{q:36} | {(s[0]['nombre'][:34] if s else '—'):34} | ext={r.get('consulta_externa')} | {time.time()-t:4.1f}s")
print("consultas externas:", ext, "de", len(EXTRA))
saved = os.environ.get("PREX_OVERPASS_URL", "")
os.environ["PREX_OVERPASS_URL"] = "http://127.0.0.1:9"   # mapa propio caído
for q in ["farmacia", "CAP más cercano"]:
    t = time.time(); r = p.search_places(q); s = r.get("sitios") or []
    print(f"[corte] {q:28} | {(s[0]['nombre'][:34] if s else '—'):34} | ext={r.get('consulta_externa')} | {time.time()-t:4.1f}s")
os.environ["PREX_OVERPASS_URL"] = saved
