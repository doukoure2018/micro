import re, json, sys, collections
root = sys.argv[1]
cant, dist = {}, collections.OrderedDict()
for line in open(root + '/docs/listd', encoding='utf-8'):
    p = [x.strip() for x in line.rstrip('\n').split('\t')]
    if len(p) < 4:
        p = re.split(r'\s{2,}', line.strip())
    if len(p) >= 5 and p[0] == 'GN' and p[3].isdigit():
        dist[(p[1], p[2], p[3])] = ' '.join(p[4:]).strip().rstrip(',').strip()
    elif len(p) == 4 and p[0] == 'GN' and p[2].isdigit():
        cant[(p[1], p[2])] = p[3].strip()
geo = collections.OrderedDict()
for (pr, ca, di), lib in sorted(dist.items()):
    geo.setdefault(pr, collections.OrderedDict()).setdefault(ca, []).append((di, lib))
orphelins = []
def nom(pr, ca, ds):
    if (pr, ca) in cant:
        return cant[(pr, ca)]
    orphelins.append((pr, ca))
    premier = dict(ds).get('301') or ds[0][1]
    m = re.match(r"^C\.[UR]\.?\s*(?:DE\s+)?(.+)$", premier, re.I)
    return (m.group(1) if m else premier).strip()
q = lambda s: json.dumps(s, ensure_ascii=False)
out = ["// GENERE par docs/outil_referentiel_geo_saf.py a partir de docs/listd (PA.PA_CANTONES et",
       "// PA.PA_DISTRITOS de SAF, extraits le 05/12/2026). Ne pas modifier a la main : regenerer.",
       "// Forme : prefecture -> sous-prefecture -> [nom, [[code district, libelle], ...]].",
       "// Une sous-prefecture sans aucun district dans SAF n'y figure pas (district obligatoire).",
       "export const GEO_SAF: Record<string, Record<string, [string, [string, string][]]>> = {"]
csv = []
n = 0
for pr, cs in geo.items():
    out.append(f"    {q(pr)}: {{")
    for ca, ds in cs.items():
        nm = nom(pr, ca, ds)
        n += len(ds)
        out.append(f"        {q(ca)}: [{q(nm)}, [" + ', '.join(f"[{q(d)}, {q(l)}]" for d, l in ds) + "]],")
    out.append("    },")
out.append("};")
open(root + '/frontend/ultima-ng-19.0.0/src/app/interface/reference-geo-saf.ts', 'w', encoding='utf-8').write('\n'.join(out) + '\n')
# cote serveur : noms des sous-prefectures (toutes celles de PA_CANTONES + orphelines nommees)
noms = dict(cant)
for pr, cs in geo.items():
    for ca, ds in cs.items():
        noms.setdefault((pr, ca), nom(pr, ca, ds))
lignes = ["# prefecture;sous-prefecture;nom — SAF PA.PA_CANTONES, extrait le 05/12/2026 (genere, voir docs/outil_referentiel_geo_saf.py)"]
lignes += [f"{pr};{ca};{nm}" for (pr, ca), nm in sorted(noms.items())]
open(root + '/micro-digiservices/ecreditservice/src/main/resources/saf/sous-prefectures.csv', 'w', encoding='utf-8').write('\n'.join(lignes) + '\n')
print(len(cant), 'sous-prefectures SAF,', n, 'districts,', sum(len(c) for c in geo.values()), 'sous-prefectures avec districts')
print('sans ligne PA_CANTONES :', sorted(set(orphelins)))
print('sans district :', len([k for k in cant if k[1] not in geo.get(k[0], {})]))
