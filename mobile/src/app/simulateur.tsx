import { useCallback, useState } from 'react';
import {
  ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, TextInput, View,
} from 'react-native';
import { useFocusEffect } from 'expo-router';
import { api, ErreurReseau } from '@/api/client';
import { jetonValide } from '@/auth/session';
import type {
  ProduitSimulateur, ReferentielSimulateur, SimulationCredit,
} from '@/api/types';
import { CIBLE_MIN, couleurs, dateCourte, espaces, montant, texte } from '@/ui/theme';

type Usage = 'REMBOURSER' | 'EMPRUNTER';

/**
 * Le simulateur de credit, devant le membre.
 *
 * <p>Cet ecran CALCULE en ligne, et c'est voulu : la regle tient en un seul endroit, le
 * serveur, qui sert aussi le poste de travail. Une formule recopiee dans le telephone finirait
 * par donner un autre chiffre que l'agence. Sans reseau, l'ecran le dit et ne montre rien.</p>
 *
 * <p>Rien n'est enregistre : ni dans la base locale, ni sur le serveur, ni dans SAF.</p>
 */
export default function Simulateur() {
  const [ref, setRef] = useState<ReferentielSimulateur | null>(null);
  const [produit, setProduit] = useState<ProduitSimulateur | null>(null);
  const [usage, setUsage] = useState<Usage>('REMBOURSER');
  const [somme, setSomme] = useState('');
  const [taux, setTaux] = useState('');
  const [duree, setDuree] = useState('');
  const [differe, setDiffere] = useState('0');
  const [periodicite, setPeriodicite] = useState('ME');
  const [base, setBase] = useState('FORFAIT_360');
  const [mode, setMode] = useState('DEGRESSIF');
  const [resultat, setResultat] = useState<SimulationCredit | null>(null);
  const [erreur, setErreur] = useState<string | null>(null);
  const [charge, setCharge] = useState(false);
  const [toutVoir, setToutVoir] = useState(false);

  const charger = useCallback(async () => {
    try {
      const jeton = await jetonValide();
      if (!jeton) {
        setErreur('Session expiree : reconnectez-vous.');
        return;
      }
      const data = await api.get<ReferentielSimulateur>('/ecredit/simulateur/referentiel', jeton);
      setRef(data ?? null);
      setErreur(null);
    } catch (e) {
      setErreur(messageDe(e));
    }
  }, []);

  // Le referentiel ne se relit que s'il manque : revenir sur l'ecran garde la saisie en cours.
  useFocusEffect(useCallback(() => { if (!ref) void charger(); }, [ref, charger]));

  /** Le produit apporte ses valeurs habituelles ; l'agent reste libre de les changer. */
  function choisir(p: ProduitSimulateur) {
    setProduit(p);
    if (p.tauxAnnuel !== null && p.tauxAnnuel !== undefined) setTaux(String(p.tauxAnnuel));
    setBase(p.base);
    setMode(p.mode);
    setResultat(null);
  }

  async function calculer() {
    const valeur = nombre(somme);
    const dureeMois = nombre(duree);
    const tauxAnnuel = nombre(taux);
    if (ref?.catalogueDisponible && !produit) {
      setErreur('Choisissez un type de credit.');
      return;
    }
    if (!valeur || !dureeMois || tauxAnnuel === null) {
      setErreur(usage === 'EMPRUNTER'
        ? 'Indiquez ce que le membre peut payer par echeance, le taux et la duree.'
        : 'Indiquez le montant, le taux et la duree.');
      return;
    }
    setCharge(true);
    setToutVoir(false);
    try {
      const jeton = await jetonValide();
      if (!jeton) {
        setErreur('Session expiree : reconnectez-vous.');
        return;
      }
      const corps = {
        typeCredit: produit?.code ?? null,
        montant: usage === 'EMPRUNTER' ? null : valeur,
        echeanceSupportable: usage === 'EMPRUNTER' ? valeur : null,
        tauxAnnuel,
        dureeMois,
        differeMois: mode === 'IN_FINE' ? 0 : nombre(differe) ?? 0,
        periodicite,
        miseEnPlace: aujourdHui(),
        premiereEcheance: null,
        base,
        mode,
      };
      const data = await api.post<{ simulation: SimulationCredit }>(
        usage === 'EMPRUNTER' ? '/ecredit/simulateur/capacite' : '/ecredit/simulateur/echeancier',
        jeton, corps);
      setResultat(data?.simulation ?? null);
      setErreur(null);
    } catch (e) {
      setResultat(null);
      setErreur(messageDe(e));
    } finally {
      setCharge(false);
    }
  }

  const lignes = resultat ? (toutVoir ? resultat.lignes : resultat.lignes.slice(0, 6)) : [];

  return (
    <ScrollView style={{ backgroundColor: couleurs.fond }} contentContainerStyle={s.page}
                keyboardShouldPersistTaps="handled">
      <Text style={s.aide}>
        Simulation non contractuelle et hors frais, calculee avec les regles de SAF. Rien n'est
        enregistre.
      </Text>

      {erreur ? <Text style={s.erreur}>{erreur}</Text> : null}

      {ref && !ref.catalogueDisponible ? (
        <Text style={s.erreur}>
          Le catalogue des produits de SAF est indisponible : saisissez vous-meme le taux.
        </Text>
      ) : null}

      <View style={s.bascule}>
        <Onglet libelle="Combien rembourser" actif={usage === 'REMBOURSER'}
                surAppui={() => { setUsage('REMBOURSER'); setResultat(null); }} />
        <Onglet libelle="Combien emprunter" actif={usage === 'EMPRUNTER'}
                surAppui={() => { setUsage('EMPRUNTER'); setResultat(null); }} />
      </View>

      {ref?.catalogueDisponible ? (
        <View style={s.bloc}>
          <Text style={s.etiquette}>Type de credit</Text>
          <View style={s.puces}>
            {ref.produits.map((p) => (
              <Puce key={p.code} libelle={p.libelle} actif={produit?.code === p.code}
                    surAppui={() => choisir(p)} />
            ))}
          </View>
          {produit ? (
            <Text style={s.repere}>
              {produit.tauxAnnuel !== null ? `${produit.tauxAnnuel} % l'an` : 'taux libre'}
              {produit.montantMax ? ` · jusqu'a ${montant(produit.montantMax)}` : ''}
              {produit.dureeMaxJours ? ` · ${produit.dureeMaxJours} jours au plus` : ''}
            </Text>
          ) : null}
        </View>
      ) : null}

      <View style={s.bloc}>
        <Champ libelle={usage === 'EMPRUNTER'
                 ? 'Ce que le membre peut payer par echeance (GNF)' : 'Montant du credit (GNF)'}
               valeur={somme} surSaisie={(v) => setSomme(milliers(v))} />
        <View style={s.rangee}>
          <Champ libelle="Taux (% l'an)" valeur={taux} surSaisie={setTaux} decimal
                 repere={nombre(taux) !== null ? `soit ${arrondi(nombre(taux)! / 12)} % par mois` : undefined} />
          <Champ libelle="Duree totale (mois)" valeur={duree} surSaisie={setDuree} />
        </View>
        {/* Une seule echeance a terme : ni differe ni periodicite n'ont de sens. */}
        {mode !== 'IN_FINE' ? (
          <>
            <Champ libelle="dont differe (mois)" valeur={differe} surSaisie={setDiffere} />

            <Text style={s.etiquette}>Periodicite</Text>
            <View style={s.puces}>
              {(ref?.periodicites ?? []).map((p) => (
                <Puce key={p.code} libelle={p.libelle} actif={periodicite === p.code}
                      surAppui={() => setPeriodicite(p.code)} />
              ))}
            </View>
          </>
        ) : null}

        <Text style={s.etiquette}>Remboursement</Text>
        <View style={s.puces}>
          {(ref?.modes ?? []).map((m) => (
            <Puce key={m.code} libelle={m.libelle} actif={mode === m.code}
                  surAppui={() => setMode(m.code)} />
          ))}
        </View>

        {mode !== 'LINEAIRE' ? (
          <>
            <Text style={s.etiquette}>Base de calcul</Text>
            <View style={s.puces}>
              {(ref?.bases ?? []).map((b) => (
                <Puce key={b.code} libelle={b.libelle} actif={base === b.code}
                      surAppui={() => setBase(b.code)} />
              ))}
            </View>
          </>
        ) : null}
      </View>

      <Pressable accessibilityRole="button" disabled={charge || !ref}
                 onPress={() => void calculer()}
                 style={({ pressed }) => [s.bouton, (pressed || charge || !ref) && s.boutonAppuye]}>
        {charge ? <ActivityIndicator color="#FFFFFF" />
          : <Text style={s.boutonTexte}>Calculer</Text>}
      </Pressable>

      {resultat ? (
        <>
          {resultat.alertes.map((a) => <Text key={a} style={s.alerte}>{a}</Text>)}

          <View style={s.chiffres}>
            {resultat.echeanceSupportable !== null ? (
              <Chiffre libelle="Montant maximal" valeur={montant(resultat.montant)} fort />
            ) : null}
            <Chiffre libelle={`Echeance la plus elevee (n° ${resultat.numeroEcheanceMax})`}
                     valeur={montant(resultat.echeanceMax)} fort />
            <Chiffre libelle="Total des interets" valeur={montant(resultat.totalInterets)} />
            <Chiffre libelle="Total a rembourser" valeur={montant(resultat.totalARembourser)} />
            <Chiffre libelle="Cout du credit" valeur={`${arrondi(resultat.coutPourcent)} % du montant`} />
          </View>

          <Text style={s.titre}>
            {resultat.nombreEcheances} echeance{resultat.nombreEcheances > 1 ? 's' : ''} · du{' '}
            {dateCourte(resultat.datePremiereEcheance)} au {dateCourte(resultat.dateDerniereEcheance)}
          </Text>
          <Text style={s.repere}>
            {resultat.periodiciteLibelle} · {resultat.modeLibelle} · {resultat.baseLibelle}
            {resultat.regleAgricole ? ' · regle agricole (1re echeance a la fin du differe)' : ''}
          </Text>

          {lignes.map((l) => (
            <View key={l.numero} style={s.ligne}>
              <View style={s.ligneHaut}>
                <Text style={s.ligneDate}>{l.numero} · {dateCourte(l.dateEcheance)}</Text>
                <Text style={[s.ligneMontant,
                  l.numero === resultat.numeroEcheanceMax && { color: couleurs.vert }]}>
                  {montant(l.montant)}
                </Text>
              </View>
              <Text style={s.ligneDetail}>
                capital {montant(l.capital)} · interets {montant(l.interet)} · reste{' '}
                {montant(l.capitalRestantApres)}
              </Text>
            </View>
          ))}

          {resultat.lignes.length > 6 ? (
            <Pressable accessibilityRole="button" onPress={() => setToutVoir(!toutVoir)}
                       style={s.lien}>
              <Text style={s.lienTexte}>
                {toutVoir ? 'Replier' : `Voir les ${resultat.lignes.length} echeances`}
              </Text>
            </Pressable>
          ) : null}
        </>
      ) : null}

      <Text style={s.pied}>
        La fiche imprimable, l'export Excel et la comparaison de scenarios sont sur le poste de
        travail. Les montants definitifs sont ceux du contrat de credit.
      </Text>
    </ScrollView>
  );
}

function Onglet({ libelle, actif, surAppui }: { libelle: string; actif: boolean; surAppui: () => void }) {
  return (
    <Pressable accessibilityRole="button" accessibilityState={{ selected: actif }}
               onPress={surAppui} style={[s.onglet, actif && s.ongletActif]}>
      <Text style={[s.ongletTexte, actif && s.ongletTexteActif]}>{libelle}</Text>
    </Pressable>
  );
}

function Puce({ libelle, actif, surAppui }: { libelle: string; actif: boolean; surAppui: () => void }) {
  return (
    <Pressable accessibilityRole="button" accessibilityState={{ selected: actif }}
               onPress={surAppui} style={[s.puce, actif && s.puceActive]}>
      <Text style={[s.puceTexte, actif && s.puceTexteActive]}>{libelle}</Text>
    </Pressable>
  );
}

function Champ({ libelle, valeur, surSaisie, decimal, repere }: {
  libelle: string; valeur: string; surSaisie: (v: string) => void; decimal?: boolean; repere?: string;
}) {
  return (
    <View style={s.champ}>
      <Text style={s.etiquette}>{libelle}</Text>
      <TextInput value={valeur} onChangeText={surSaisie} style={s.saisie}
                 keyboardType={decimal ? 'decimal-pad' : 'number-pad'}
                 accessibilityLabel={libelle} />
      {repere ? <Text style={s.repere}>{repere}</Text> : null}
    </View>
  );
}

function Chiffre({ libelle, valeur, fort }: { libelle: string; valeur: string; fort?: boolean }) {
  return (
    <View style={[s.chiffre, fort && s.chiffreFort]}>
      <Text style={s.chiffreLibelle}>{libelle}</Text>
      <Text style={[s.chiffreValeur, fort && { color: couleurs.vertFonce }]}>{valeur}</Text>
    </View>
  );
}

/** « 2 000 000 », « 2,5 » ou « 2.5 » → nombre ; vide ou illisible → null. */
function nombre(saisie: string): number | null {
  const propre = saisie.replace(/[\s  ]/g, '').replace(',', '.');
  if (propre === '') return null;
  const n = Number(propre);
  return Number.isFinite(n) && n >= 0 ? n : null;
}

/** Les milliers se lisent en cours de frappe : « 2000000 » devient « 2 000 000 ». */
function milliers(saisie: string): string {
  const chiffres = saisie.replace(/\D/g, '');
  return chiffres.replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
}

function arrondi(valeur: number): string {
  return new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 2 }).format(valeur);
}

/** La date locale du telephone, au format du serveur (toISOString decalerait d'un jour). */
function aujourdHui(): string {
  const d = new Date();
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const jj = String(d.getDate()).padStart(2, '0');
  return `${d.getFullYear()}-${mm}-${jj}`;
}

function messageDe(e: unknown): string {
  if (e instanceof ErreurReseau) return 'Pas de reseau : le simulateur se calcule en ligne.';
  return e instanceof Error ? e.message : 'Erreur inconnue';
}

const s = StyleSheet.create({
  page: { padding: espaces.l, gap: espaces.m, paddingBottom: espaces.xxl },
  aide: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  erreur: {
    fontSize: texte.petit, color: couleurs.ambre, backgroundColor: couleurs.ambreClair,
    borderRadius: 10, padding: espaces.m,
  },
  alerte: {
    fontSize: texte.petit, color: couleurs.ambre, backgroundColor: couleurs.ambreClair,
    borderRadius: 10, padding: espaces.m,
  },
  bascule: {
    flexDirection: 'row', backgroundColor: couleurs.surface, borderRadius: 12,
    borderWidth: 1, borderColor: couleurs.bord, overflow: 'hidden',
  },
  onglet: { flex: 1, minHeight: CIBLE_MIN, alignItems: 'center', justifyContent: 'center', padding: espaces.s },
  ongletActif: { backgroundColor: couleurs.vert },
  ongletTexte: { fontSize: texte.petit, fontWeight: '600', color: couleurs.texte, textAlign: 'center' },
  ongletTexteActif: { color: '#FFFFFF' },
  bloc: {
    backgroundColor: couleurs.surface, borderRadius: 12, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord, gap: espaces.s,
  },
  rangee: { flexDirection: 'row', gap: espaces.m },
  champ: { flex: 1, gap: 2 },
  etiquette: { fontSize: texte.minuscule, color: couleurs.texteSecondaire, fontWeight: '600' },
  saisie: {
    minHeight: CIBLE_MIN, borderWidth: 1, borderColor: couleurs.bord, borderRadius: 10,
    paddingHorizontal: espaces.m, fontSize: texte.sousTitre, color: couleurs.texte,
    backgroundColor: couleurs.fond,
  },
  repere: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  puces: { flexDirection: 'row', flexWrap: 'wrap', gap: espaces.s },
  puce: {
    minHeight: CIBLE_MIN, paddingHorizontal: espaces.m, borderRadius: 22, justifyContent: 'center',
    borderWidth: 1, borderColor: couleurs.bord, backgroundColor: couleurs.fond,
  },
  puceActive: { backgroundColor: couleurs.vertClair, borderColor: couleurs.vert },
  puceTexte: { fontSize: texte.petit, color: couleurs.texte },
  puceTexteActive: { color: couleurs.vertFonce, fontWeight: '700' },
  bouton: {
    minHeight: 52, borderRadius: 12, backgroundColor: couleurs.vert,
    alignItems: 'center', justifyContent: 'center',
  },
  boutonAppuye: { opacity: 0.6 },
  boutonTexte: { color: '#FFFFFF', fontSize: texte.corps, fontWeight: '700' },
  chiffres: { gap: espaces.s },
  chiffre: {
    backgroundColor: couleurs.surface, borderRadius: 12, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord,
  },
  chiffreFort: { backgroundColor: couleurs.vertClair, borderColor: couleurs.vert },
  chiffreLibelle: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  chiffreValeur: { fontSize: texte.titre, fontWeight: '700', color: couleurs.texte },
  titre: { fontSize: texte.sousTitre, fontWeight: '600', color: couleurs.texte, marginTop: espaces.s },
  ligne: {
    backgroundColor: couleurs.surface, borderRadius: 10, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord, gap: 2,
  },
  ligneHaut: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' },
  ligneDate: { fontSize: texte.petit, color: couleurs.texte, fontWeight: '600' },
  ligneMontant: { fontSize: texte.corps, fontWeight: '700', color: couleurs.texte },
  ligneDetail: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  lien: {
    minHeight: 48, borderRadius: 12, borderWidth: 1, borderColor: couleurs.bord,
    backgroundColor: couleurs.surface, alignItems: 'center', justifyContent: 'center',
  },
  lienTexte: { fontSize: texte.petit, color: couleurs.vert, fontWeight: '600' },
  pied: { fontSize: texte.minuscule, color: couleurs.texteSecondaire, marginTop: espaces.s },
});
