import { useCallback, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { Link, useFocusEffect } from 'expo-router';
import type { CreditPortefeuille, Indicateurs } from '@/api/types';
import { portefeuilleLocal } from '@/db/visites';
import { estOuverte, CLES, lireEtat } from '@/db/base';
import {
  calculerRisque, ecartPoints, indicateursLocaux, par30, poidsLourds, points, pourcent,
  retard, tauxSemainePrecedente,
} from '@/portefeuille/risque';
import { BarreBalance } from '@/ui/BarreBalance';
import { couleurs, dateCourte, espaces, montant, texte } from '@/ui/theme';

type Vue = 'BALANCE' | 'CUMULE';

/**
 * Le portefeuille a risque de l'agent, lu dans sa copie locale : il s'ouvre sans reseau.
 * Memes tranches et meme regle que l'ecran web ; seuls ses credits y comptent.
 */
export default function MonRisque() {
  const [credits, setCredits] = useState<CreditPortefeuille[]>([]);
  const [indicateurs, setIndicateurs] = useState<Indicateurs | null>(null);
  const [lu, setLu] = useState<string | null>(null);
  const [vue, setVue] = useState<Vue>('BALANCE');

  useFocusEffect(useCallback(() => {
    if (!estOuverte()) return;
    void (async () => {
      setCredits(await portefeuilleLocal());
      setIndicateurs(await indicateursLocaux());
      setLu(await lireEtat(CLES.dernierePhotoPortefeuille));
    })();
  }, []));

  const r = calculerRisque(credits);
  const avant = tauxSemainePrecedente(indicateurs?.semainePrecedente ?? null);
  const sommeTranches = r.tranches.reduce((t, x) => t + x.encours, 0);
  const montantsIncomplets = r.avecMontant < r.credits;
  const lourds = poidsLourds(credits);
  const plusLourd = lourds[0];
  // Les PAR egaux se suivent quand aucune tranche intermediaire n'a de credit : le dire,
  // sinon six cases identiques font croire a une erreur d'affichage.
  const parEgaux = r.par.filter((p) => p.seuil < 712
    && Math.abs((p.mesure.taux ?? 0) - (r.par[0]?.mesure.taux ?? 0)) < 0.05).length;

  return (
    <ScrollView style={{ backgroundColor: couleurs.fond }} contentContainerStyle={s.page}>
      <Text style={s.aide}>
        Lu le {dateCourte(lu)} · seuls les credits qui vous sont affectes comptent
      </Text>

      {/* Un seul credit qui fait la moitie de l'encours fait aussi le taux : le dire d'abord. */}
      {plusLourd && plusLourd.part !== null && plusLourd.part >= 50 ? (
        <Link href={{ pathname: '/credit/[cle]',
                      params: { cle: `${plusLourd.credit.codAgencia}-${plusLourd.credit.numCredito}` } }}
              asChild>
          <Pressable accessibilityRole="button" style={s.alerteConcentration}>
            <Text style={s.alerteTitre}>
              Un seul credit fait {pourcent(plusLourd.part)} de votre encours
            </Text>
            <Text style={s.alerteTexte}>
              {plusLourd.credit.nomClient ?? `Credit ${plusLourd.credit.codAgencia}/${plusLourd.credit.numCredito}`}
              {' · '}{montant(plusLourd.credit.encours)} · {retard(plusLourd.credit)} j de retard.
              {' '}Sans lui, votre PAR 30 serait de {pourcent(sansLui(r, plusLourd.credit.encours ?? 0))}.
            </Text>
            <Text style={s.alerteLien}>Ouvrir la fiche ›</Text>
          </Pressable>
        </Link>
      ) : null}

      <View style={s.grille}>
        <Case libelle="CREDITS EN COURS" valeur={String(r.credits)} />
        <Case libelle="ENCOURS" valeur={montant(r.encours)} petit />
        <Case libelle="PAJ — A JOUR" valeur={pourcent(r.paj.taux)} couleur={couleurs.vert}
              fond={couleurs.vertClair} detail={`${montant(r.paj.encours)} · ${r.paj.nombre} credits`} />
        <Case libelle="EN RETARD (1 J ET +)" valeur={pourcent(r.enRetard.taux)} couleur={couleurs.rouge}
              detail={`${montant(r.enRetard.encours)} · ${r.enRetard.nombre} credits`} />
      </View>
      {montantsIncomplets ? (
        <Text style={[s.aide, { color: couleurs.ambre }]}>
          {r.credits - r.avecMontant} credit(s) sans montant lu dans SAF : comptes en nombre, pas en encours.
        </Text>
      ) : null}

      <View style={s.bascule} accessibilityRole="tablist">
        {(['BALANCE', 'CUMULE'] as Vue[]).map((v) => (
          <Pressable key={v} accessibilityRole="tab" accessibilityState={{ selected: vue === v }}
                     onPress={() => setVue(v)} style={[s.basculeBouton, vue === v && s.basculeActif]}>
            <Text style={[s.basculeTexte, vue === v && s.basculeTexteActif]}>
              {v === 'BALANCE' ? 'Balance agee' : 'PAR cumule'}
            </Text>
          </Pressable>
        ))}
      </View>

      {vue === 'BALANCE' ? (
        <View style={s.carte}>
          <Text style={s.titre}>Repartition de l'encours par anciennete du retard</Text>
          {r.encours > 0 ? <BarreBalance risque={r} hauteur={14} /> : null}
          {r.tranches.map((t) => (
            <View key={t.cle} style={[s.tranche, t.nombre === 0 && s.trancheVide]}>
              <View style={[s.puce, { backgroundColor: t.teinte }]} />
              <View style={{ flex: 1, gap: 4 }}>
                <View style={s.trancheLigne}>
                  <Text style={s.trancheNom}>{t.libelle}</Text>
                  <Text style={[s.trancheTaux, { color: t.nombre === 0 ? couleurs.texteSecondaire : t.texte }]}>
                    {t.nombre === 0 ? '—' : pourcent(t.taux)}
                  </Text>
                </View>
                {t.nombre > 0 ? (
                  <>
                    <Barre part={t.taux} teinte={t.teinte} />
                    <Text style={s.trancheDetail}>
                      {montant(t.encours)} · {t.nombre} credit{t.nombre > 1 ? 's' : ''}
                    </Text>
                  </>
                ) : (
                  <Text style={s.trancheDetail}>aucun credit</Text>
                )}
              </View>
            </View>
          ))}
          <Text style={[s.aide, { color: couleurs.vert }]}>
            PAJ + tranches = {montant(sommeTranches)}
            {Math.round(sommeTranches) === Math.round(r.encours) ? ' = encours' : ` ≠ encours ${montant(r.encours)}`}
          </Text>
        </View>
      ) : (
        <View style={{ gap: espaces.s }}>
          <Text style={s.aide}>
            PAR N : encours des credits dont la plus ancienne echeance impayee a N jours ou plus.
            Les PAR ne s'additionnent pas.
          </Text>
          <View style={s.carte}>
            {r.par.map((p) => (
              <View key={p.seuil} style={s.tranche}>
                <View style={{ flex: 1, gap: 4 }}>
                  <View style={s.trancheLigne}>
                    <Text style={s.trancheNom}>PAR {p.seuil}</Text>
                    <Text style={[s.trancheTaux, { color: p.seuil >= 712 ? '#5E1410' : couleurs.rouge }]}>
                      {pourcent(p.mesure.taux)}
                    </Text>
                  </View>
                  <Barre part={p.mesure.taux} teinte={p.seuil >= 712 ? '#5E1410' : couleurs.rouge} />
                  <Text style={s.trancheDetail}>
                    {montant(p.mesure.encours)} · {p.mesure.nombre} credit{p.mesure.nombre > 1 ? 's' : ''}
                    {' '}a {p.seuil} j et plus
                  </Text>
                </View>
              </View>
            ))}
            {parEgaux > 1 ? (
              <Text style={s.aide}>
                Les PAR 30 a {r.par[parEgaux - 1]?.seuil} sont egaux : aucun de vos credits n'a
                entre 30 et {(r.par[parEgaux - 1]?.seuil ?? 30) - 1} jours de retard, ceux qui ont
                passe 30 jours en sont tous a {r.par[parEgaux - 1]?.seuil} ou plus.
              </Text>
            ) : null}
          </View>
        </View>
      )}

      {lourds.length > 0 ? (
        <View style={s.carte}>
          <Text style={s.titre}>Les credits qui pesent le plus</Text>
          <Text style={s.aide}>En retard de 30 jours et plus, du plus gros encours au plus petit.</Text>
          {lourds.map(({ credit: c, part }) => (
            <Link key={`${c.codAgencia}-${c.numCredito}`}
                  href={{ pathname: '/credit/[cle]', params: { cle: `${c.codAgencia}-${c.numCredito}` } }}
                  asChild>
              <Pressable accessibilityRole="button" style={s.lourd}>
                <View style={{ flex: 1 }}>
                  <Text style={s.trancheNom} numberOfLines={1}>
                    {c.nomClient ?? `Credit ${c.codAgencia}/${c.numCredito}`}
                  </Text>
                  <Text style={s.trancheDetail} numberOfLines={1}>
                    {montant(c.encours)} · {retard(c)} j · {c.produit ?? 'produit inconnu'}
                  </Text>
                </View>
                <Text style={[s.trancheTaux, { color: couleurs.rouge }]}>{pourcent(part)}</Text>
              </Pressable>
            </Link>
          ))}
        </View>
      ) : null}

      <View style={s.carte}>
        <Text style={s.titre}>Par rapport a la semaine precedente</Text>
        {avant ? (
          <>
            <View style={s.ligneComparaison}>
              <Text style={[s.col, s.entete]}>Indicateur</Text>
              <Text style={[s.col, s.entete, s.droite]}>{dateCourte(avant.date).substring(0, 5)}</Text>
              <Text style={[s.col, s.entete, s.droite]}>Aujourd'hui</Text>
            </View>
            <Comparaison nom="PAJ" avant={pourcent(avant.paj)} maintenant={pourcent(r.paj.taux)}
                         ecart={ecartPoints(r.paj.taux, avant.paj)} hausseMauvaise={false} />
            <Comparaison nom="PAR 30" avant={pourcent(avant.par30)} maintenant={pourcent(par30(r))}
                         ecart={ecartPoints(par30(r), avant.par30)} hausseMauvaise />
            <Comparaison nom="PAR 90" avant={pourcent(avant.par90)}
                         maintenant={pourcent(r.par.find((p) => p.seuil === 90)?.mesure.taux ?? null)}
                         ecart={ecartPoints(r.par.find((p) => p.seuil === 90)?.mesure.taux ?? null, avant.par90)}
                         hausseMauvaise />
            <Comparaison nom="En retard" avant={String(avant.nbEnRetard)} maintenant={String(r.enRetard.nombre)}
                         ecart={r.enRetard.nombre - avant.nbEnRetard} hausseMauvaise entier />
            <Comparaison nom="Credits" avant={String(avant.nbCredits)} maintenant={String(r.credits)}
                         ecart={r.credits - avant.nbCredits} entier />
          </>
        ) : (
          <Text style={s.aide}>
            Pas encore de photo d'il y a une semaine pour votre portefeuille (elle est prise chaque
            matin a 08h40) : synchronisez, ou revenez dans quelques jours.
          </Text>
        )}
      </View>

      <Link href="/produits" asChild>
        <Pressable style={s.lien} accessibilityRole="button">
          <Text style={s.lienTexte}>PAR par produit</Text>
          <Text style={s.lienTexte}>›</Text>
        </Pressable>
      </Link>
    </ScrollView>
  );
}

/** Ce que serait le PAR 30 sans un credit donne (en retard de 30 j et plus). */
function sansLui(r: ReturnType<typeof calculerRisque>, encoursDuCredit: number): number | null {
  const par30Encours = r.par.find((p) => p.seuil === 30)?.mesure.encours ?? 0;
  const reste = r.encours - encoursDuCredit;
  return reste > 0 ? ((par30Encours - encoursDuCredit) / reste) * 100 : null;
}

/** Une barre de proportion, sur toute la largeur : 92 % se voit avant de se lire. */
function Barre({ part, teinte }: { part: number | null; teinte: string }) {
  const largeur = Math.max(0, Math.min(100, part ?? 0));
  return (
    <View style={s.barreFond}>
      <View style={[s.barre, { width: `${largeur}%`, minWidth: largeur > 0 ? 3 : 0, backgroundColor: teinte }]} />
    </View>
  );
}

function Case({ libelle, valeur, detail, couleur, fond, petit }: {
  libelle: string; valeur: string; detail?: string; couleur?: string; fond?: string; petit?: boolean;
}) {
  return (
    <View style={[s.case, fond ? { backgroundColor: fond } : null]}>
      <Text style={[s.caseLibelle, couleur ? { color: couleur } : null]}>{libelle}</Text>
      <Text style={[petit ? s.caseValeurPetite : s.caseValeur, couleur ? { color: couleur } : null]}
            numberOfLines={1} adjustsFontSizeToFit>{valeur}</Text>
      {detail ? <Text style={s.caseDetail}>{detail}</Text> : null}
    </View>
  );
}

function Comparaison({ nom, avant, maintenant, ecart, hausseMauvaise, entier }: {
  nom: string; avant: string; maintenant: string; ecart: number | null;
  hausseMauvaise?: boolean; entier?: boolean;
}) {
  const sens = ecart === null || Math.abs(ecart) < 0.05 ? 0 : ecart > 0 ? 1 : -1;
  const couleur = hausseMauvaise === undefined || sens === 0 ? couleurs.texteSecondaire
    : (sens > 0) === hausseMauvaise ? couleurs.rouge : couleurs.vert;
  const texteEcart = ecart === null ? '' : entier
    ? (ecart === 0 ? '=' : `${ecart > 0 ? '+' : '−'}${Math.abs(ecart)}`)
    : points(ecart);
  return (
    <View style={s.ligneComparaison}>
      <Text style={[s.col, s.nom]}>{nom}</Text>
      <Text style={[s.col, s.droite, s.avant]}>{avant}</Text>
      <Text style={[s.col, s.droite]}>
        <Text style={s.maintenant}>{maintenant}</Text>
        {texteEcart ? <Text style={[s.ecart, { color: couleur }]}>{`  ${texteEcart}`}</Text> : null}
      </Text>
    </View>
  );
}

const s = StyleSheet.create({
  page: { padding: espaces.l, gap: espaces.m, paddingBottom: espaces.xxl },
  aide: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  grille: { flexDirection: 'row', flexWrap: 'wrap', gap: espaces.s },
  case: {
    width: '48.5%', flexGrow: 1, backgroundColor: couleurs.surface, borderRadius: 14,
    borderWidth: 1, borderColor: couleurs.bord, padding: espaces.m, gap: 2,
  },
  caseLibelle: { fontSize: texte.minuscule, fontWeight: '600', color: couleurs.texteSecondaire },
  caseValeur: { fontSize: 24, fontWeight: '700', color: couleurs.texte },
  caseValeurPetite: { fontSize: 17, fontWeight: '700', color: couleurs.texte, marginTop: 4 },
  caseDetail: { fontSize: texte.minuscule, color: '#3D4B44' },
  bascule: { flexDirection: 'row', gap: 4, backgroundColor: '#E4E8E1', borderRadius: 12, padding: 4 },
  basculeBouton: { flex: 1, minHeight: 44, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  basculeActif: { backgroundColor: couleurs.surface },
  basculeTexte: { fontSize: texte.petit, fontWeight: '600', color: '#3D4B44' },
  basculeTexteActif: { color: couleurs.vert },
  carte: {
    backgroundColor: couleurs.surface, borderRadius: 14, borderWidth: 1, borderColor: couleurs.bord,
    padding: 14, gap: espaces.m,
  },
  titre: { fontSize: texte.corps, fontWeight: '600', color: couleurs.texte },
  tranche: {
    flexDirection: 'row', alignItems: 'center', gap: 10, minHeight: 44,
    borderTopWidth: 1, borderTopColor: '#EEF1EC', paddingTop: espaces.s,
  },
  puce: { width: 12, height: 12, borderRadius: 3 },
  trancheNom: { fontSize: texte.petit, fontWeight: '600', color: couleurs.texte, flexShrink: 1 },
  trancheVide: { opacity: 0.55 },
  trancheLigne: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: espaces.s },
  barreFond: { height: 8, borderRadius: 4, backgroundColor: '#EEF1EC', overflow: 'hidden' },
  barre: { height: 8, borderRadius: 4 },
  lourd: {
    flexDirection: 'row', alignItems: 'center', gap: espaces.s, minHeight: 48,
    borderTopWidth: 1, borderTopColor: '#EEF1EC', paddingTop: espaces.s,
  },
  alerteConcentration: {
    backgroundColor: '#FDECEA', borderRadius: 14, borderWidth: 1, borderColor: '#F3B8B1',
    padding: 14, gap: 4,
  },
  alerteTitre: { fontSize: texte.corps, fontWeight: '700', color: '#A52A1D' },
  alerteTexte: { fontSize: texte.petit, color: couleurs.texte },
  alerteLien: { fontSize: texte.petit, fontWeight: '600', color: '#A52A1D', marginTop: 2 },
  trancheDetail: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  trancheTaux: { fontSize: texte.corps, fontWeight: '700' },
  ligneComparaison: {
    flexDirection: 'row', gap: espaces.s, borderTopWidth: 1, borderTopColor: '#EEF1EC', paddingTop: espaces.s,
  },
  col: { flex: 1, fontSize: texte.petit, color: couleurs.texte },
  entete: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  droite: { textAlign: 'right' },
  nom: { fontWeight: '600' },
  avant: { color: couleurs.texteSecondaire },
  maintenant: { fontWeight: '700' },
  ecart: { fontSize: texte.minuscule, fontWeight: '600' },
  lien: {
    minHeight: 52, backgroundColor: couleurs.surface, borderRadius: 14, borderWidth: 1,
    borderColor: couleurs.bord, paddingHorizontal: 14, flexDirection: 'row',
    alignItems: 'center', justifyContent: 'space-between',
  },
  lienTexte: { fontSize: texte.corps, fontWeight: '600', color: couleurs.texte },
});
