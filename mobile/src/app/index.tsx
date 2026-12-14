import { useCallback, useState } from 'react';
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native';
import { Link, Redirect, useFocusEffect } from 'expo-router';
import { Ionicons } from '@expo/vector-icons';
import { profilGarde } from '@/auth/session';
import type { Profil } from '@/api/types';
import { compterReclamationsEnAttente, dossiersLocaux, portefeuilleLocal } from '@/db/visites';
import { compterAgriEnAttente } from '@/db/agri';
import { compterNonLues } from '@/db/notifications';
import { estOuverte } from '@/db/base';
import type { CreditPortefeuille, Indicateurs } from '@/api/types';
import { etatDeLaFile, synchroniser } from '@/sync/moteur';
import { couleurRetard, couleurs, dateCourte, espaces, heureCourte, montant, texte } from '@/ui/theme';
import {
  aFaire, calculerRisque, ecartPoints, indicateursLocaux, par30, points, pourcent, retard,
  risqueParProduit, tauxSemainePrecedente, libelleProduit,
} from '@/portefeuille/risque';
import { BarreBalance } from '@/ui/BarreBalance';

type OngletAFaire = 'PAJ' | 'NOUVEAUX' | 'ANCIENS';

/**
 * L'ecran d'ouverture : ce que l'agent doit faire aujourd'hui, et l'etat de sa file.
 *
 * <p>Tout vient de la copie locale : l'ecran s'affiche entierement hors connexion, et la date
 * de cette copie est ecrite en haut pour qu'aucun chiffre ne soit pris pour celui de l'instant.</p>
 */
export default function Aujourdhui() {
  const [profil, setProfil] = useState<Profil | null>(null);
  const [credits, setCredits] = useState<CreditPortefeuille[]>([]);
  const [enAttente, setEnAttente] = useState(0);
  const [derniere, setDerniere] = useState<string | null>(null);
  const [rafraichit, setRafraichit] = useState(false);
  const [dossiersAFaire, setDossiersAFaire] = useState(0);
  const [agriEnAttente, setAgriEnAttente] = useState(0);
  const [reclamationsEnAttente, setReclamationsEnAttente] = useState(0);
  const [notificationsNonLues, setNotificationsNonLues] = useState(0);
  const [indicateurs, setIndicateurs] = useState<Indicateurs | null>(null);
  const [onglet, setOnglet] = useState<OngletAFaire>('PAJ');

  const charger = useCallback(async () => {
    setProfil(await profilGarde());
    if (!estOuverte()) return;
    setCredits(await portefeuilleLocal());
    // Les tuiles portent un chiffre quand il y a quelque chose a faire : c'est ce chiffre,
    // pas l'intitule, qui fait ouvrir l'ecran.
    setDossiersAFaire((await dossiersLocaux(false)).filter((d) => d.attendLAgent).length);
    setAgriEnAttente(await compterAgriEnAttente());
    setReclamationsEnAttente(await compterReclamationsEnAttente());
    setNotificationsNonLues(await compterNonLues());
    setIndicateurs(await indicateursLocaux());
    const { compte, derniere: d } = await etatDeLaFile();
    setEnAttente(compte.EN_ATTENTE + compte.ENVOI);
    setDerniere(d);
  }, []);

  useFocusEffect(useCallback(() => { void charger(); }, [charger]));

  const surRafraichir = useCallback(async () => {
    setRafraichit(true);
    await synchroniser({ force: true });
    await charger();
    setRafraichit(false);
  }, [charger]);

  /*
    « A jour » ne voulait pas dire ce qu'on y lisait. Le mot repondait a la FILE D'ENVOI —
    rien ne reste a transmettre — et l'agent le lisait comme « vos donnees sont fraiches ».
    Le 18/11, apres un changement de format qui refait la copie locale, l'ecran annoncait
    « a jour » au-dessus d'un portefeuille a zero credit. Un ecran rassurant sur une copie
    vide est pire que pas d'ecran du tout : il n'y a plus de raison d'aller voir.
  */
  const copieVide = credits.length === 0;
  const heuresDepuis = derniere
    ? (Date.now() - new Date(derniere).getTime()) / 3_600_000
    : null;
  const copieVieille = heuresDepuis !== null && heuresDepuis > 24;

  // Le portefeuille, c'est ce que SAF porte. Une affectation dont SAF n'a plus le credit est
  // comptee a part : sinon le telephone annonce 90 credits la ou le web en compte 89.
  const portefeuille = credits.filter((c) => !c.horsCreditsVivants);
  const clos = credits.filter((c) => c.horsCreditsVivants);
  // Un encours inconnu n'est pas un encours nul : sans un seul montant lu, l'ecran le dit.
  const risque = calculerRisque(credits);
  const sansMontant = portefeuille.length > 0 && risque.avecMontant === 0;
  const travail = aFaire(credits);
  const produits = risqueParProduit(credits);
  const pireProduit = produits.find((p) => (par30(p.risque) ?? 0) > 0);
  const avant = tauxSemainePrecedente(indicateurs?.semainePrecedente ?? null);
  const ecartPar30 = ecartPoints(par30(risque), avant?.par30 ?? null);
  const corrections = indicateurs?.societariat?.corrections ?? null;
  const aReprendre = corrections ? corrections.aCorriger + corrections.rejetees : null;
  const promesses = portefeuille.filter((c) => c.promesseDate && retard(c) === 0);

  // Un directeur d'agence ne porte pas de portefeuille : les credits sont affectes a SES
  // agents, pas a lui. Son ecran d'ouverture est son equipe.
  if (profil?.role === 'DA') {
    return <Redirect href="/equipe" />;
  }

  return (
    <ScrollView
      style={{ backgroundColor: couleurs.fond }}
      contentContainerStyle={s.page}
      refreshControl={<RefreshControl refreshing={rafraichit} onRefresh={surRafraichir} />}
    >
      <View style={s.enteteLigne}>
        <View style={s.entete}>
          <Text style={s.bonjour}>Bonjour</Text>
          <Text style={s.nom} numberOfLines={2}>{profil?.nom ?? '—'}</Text>
          <Text style={s.lieu}>
            {profil?.pointVente ?? '—'}
            {profil?.codAgencia ? ` (${profil.codAgencia})` : ''}
          </Text>
        </View>
      </View>

      <Link href="/synchronisation" asChild>
        <Pressable style={s.bandeau}>
          <Text style={s.bandeauTexte}>
            {copieVide
              ? 'Portefeuille a recevoir : lancez une synchronisation'
              : derniere
                ? `Donnees du ${dateCourte(derniere)} a ${heureCourte(derniere)}`
                : 'Jamais synchronise'}
          </Text>
          {enAttente > 0 ? (
            <Text style={s.badge}>{enAttente} en attente</Text>
          ) : copieVide || copieVieille ? (
            <Text style={s.badge}>a synchroniser</Text>
          ) : (
            <Text style={s.badgeCalme}>rien en attente</Text>
          )}
        </Pressable>
      </Link>

      {/*
        Le portefeuille a risque en tete : c'est ce sur quoi l'agent est juge. PAJ, PAR 30 et
        retards, la balance agee, et l'ecart a la semaine precedente (photo de 08h40).
      */}
      <Link href="/risque" asChild>
        <Pressable style={s.carte} accessibilityRole="button"
                   accessibilityLabel="Mon portefeuille a risque, voir le detail">
          <View style={s.carteTete}>
            <Text style={s.carteLibelle}>MON PORTEFEUILLE A RISQUE</Text>
            <Text style={s.lienDetail}>Detail ›</Text>
          </View>
          <Text style={s.carteValeur}>
            {portefeuille.length} credits
            {sansMontant ? ' · montants indisponibles' : ` · ${montant(risque.encours)}`}
          </Text>
          <View style={s.kpis}>
            <Kpi libelle="PAJ" valeur={pourcent(risque.paj.taux)}
                 detail={`${risque.paj.nombre} credits`} couleur={couleurs.vert} fond={couleurs.vertClair} />
            <Kpi libelle="PAR 30" valeur={pourcent(par30(risque))}
                 detail={`${risque.par[0]?.mesure.nombre ?? 0} credits`} couleur={couleurs.rouge} fond={couleurs.rougeClair} />
            <Kpi libelle="En retard" valeur={String(risque.enRetard.nombre)}
                 detail={travail.nouveaux.length > 0 ? `dont ${travail.nouveaux.length} nouveau${travail.nouveaux.length > 1 ? 'x' : ''}` : 'aucun nouveau'}
                 couleur={couleurs.ambre} fond={couleurs.ambreClair} />
          </View>
          {risque.encours > 0 ? <BarreBalance risque={risque} /> : null}
          {avant ? (
            <View style={s.semaine}>
              <Text style={s.semaineTexte}>
                PAR 30 au {dateCourte(avant.date).substring(0, 5)} : {pourcent(avant.par30)}
              </Text>
              {ecartPar30 !== null ? (
                <Text style={[s.semaineEcart, { color: ecartPar30 > 0.05 ? couleurs.rouge
                  : ecartPar30 < -0.05 ? couleurs.vert : couleurs.texteSecondaire }]}>
                  {ecartPar30 > 0.05 ? '▲ ' : ecartPar30 < -0.05 ? '▼ ' : ''}{points(ecartPar30)}
                </Text>
              ) : null}
            </View>
          ) : null}
          {clos.length > 0 ? (
            <Text style={s.aFermer}>
              {clos.length === 1
                ? '1 credit rembourse ou clos vous est encore affecte'
                : `${clos.length} credits rembourses ou clos vous sont encore affectes`}
            </Text>
          ) : null}
          {profil?.note !== null && profil?.note !== undefined ? (
            <Text style={s.score}>Mon score du jour : {profil.note} / 100 · classe {profil.classe}</Text>
          ) : null}
        </Pressable>
      </Link>

      <View style={s.duo}>
        <Link href="/produits" asChild>
          <Pressable style={s.petiteCarte} accessibilityRole="button">
            <Text style={s.petiteTitre}>PAR par produit</Text>
            <Text style={s.petiteDetail}>{produits.length} produit{produits.length > 1 ? 's' : ''}</Text>
            {pireProduit ? (
              <Text style={[s.petiteAlerte, { color: couleurs.rouge }]} numberOfLines={2}>
                Pire : {libelleProduit(pireProduit.produit)} {pourcent(par30(pireProduit.risque))}
              </Text>
            ) : null}
          </Pressable>
        </Link>
        <Link href="/societariat" asChild>
          <Pressable style={s.petiteCarte} accessibilityRole="button">
            <Text style={s.petiteTitre}>Societariat</Text>
            <Text style={s.petiteDetail}>
              {corrections && corrections.total > 0
                ? `Lot : ${corrections.terminees}/${corrections.total} terminees`
                : `${indicateurs?.societariat?.membres?.nombre ?? '—'} membres`}
            </Text>
            {aReprendre !== null && aReprendre > 0 ? (
              <Text style={[s.petiteAlerte, { color: couleurs.ambre }]}>
                {aReprendre} fiche{aReprendre > 1 ? 's' : ''} a reprendre
              </Text>
            ) : null}
          </Pressable>
        </Link>
      </View>

      {/*
        Les actions tiennent sur une grille : trois tuiles par rangee, une icone, un mot, et un
        chiffre quand quelque chose attend. Trois cartes empilees prenaient la moitie de
        l'ecran et se lisaient comme du texte ; une grille se reconnait d'un coup d'oeil.
      */}
      <View style={s.grille}>
        <Tuile href="/portefeuille" icone="wallet-outline" libelle="Portefeuille"
               compte={risque.enRetard.nombre} teinte={couleurs.vert} />
        <Tuile href="/dossiers" icone="folder-open-outline" libelle="Mes dossiers"
               compte={dossiersAFaire} teinte={couleurs.bleu} />
        <Tuile href="/agri" icone="leaf-outline" libelle="Collecte agricole"
               compte={agriEnAttente} teinte="#4F7F2A" />
        <Tuile href="/reclamations" icone="megaphone-outline" libelle="Signaler"
               compte={reclamationsEnAttente} teinte={couleurs.ambre} />
        <Tuile href="/synchronisation" icone="cloud-upload-outline" libelle="Synchroniser"
               compte={enAttente} teinte="#2A4F9E" />
        <Tuile href="/notifications" icone="notifications-outline" libelle="Notifications"
               compte={notificationsNonLues} teinte={couleurs.vertFonce} />
      </View>

      <Text style={s.titreSection}>A faire aujourd'hui</Text>
      <View style={s.onglets} accessibilityRole="tablist">
        <OngletBouton actif={onglet === 'PAJ'} libelle={`A jour · ${travail.paj.length}`}
                      surAppui={() => setOnglet('PAJ')} />
        <OngletBouton actif={onglet === 'NOUVEAUX'}
                      libelle={`Nouveaux · ${travail.nouveaux.length + travail.recents.length}`}
                      surAppui={() => setOnglet('NOUVEAUX')} />
        <OngletBouton actif={onglet === 'ANCIENS'} libelle={`Anciens · ${travail.nbAnciens}`}
                      surAppui={() => setOnglet('ANCIENS')} />
      </View>

      {onglet === 'PAJ' ? (
        <>
          <Text style={s.aide}>
            Credits a jour dont une echeance tombe dans les 7 jours : les garder hors du retard.
          </Text>
          {travail.paj.length === 0 ? (
            <Text style={s.vide}>
              Aucune echeance dans les 7 jours parmi vos {travail.nbPaj} credits a jour.
            </Text>
          ) : travail.paj.slice(0, 15).map(({ credit: c, dansJours }) => (
            <LigneCredit key={cle(c)} c={c}
                         detail={`Echeance le ${dateCourte(c.prochaineEcheance)} · ${montant(c.prochaineEcheanceMontant)}`}
                         pastille={dansJours === 0 ? "aujourd'hui" : dansJours === 1 ? 'demain' : `dans ${dansJours} j`}
                         couleur={couleurs.vert} fond={couleurs.vertClair} />
          ))}
          {promesses.length > 0 ? (
            <>
              <Text style={s.sousTitre}>Promesses a verifier</Text>
              {promesses.slice(0, 5).map((c) => (
                <LigneCredit key={`p-${cle(c)}`} c={c}
                             detail={`Promesse du ${dateCourte(c.promesseDate)} · ${montant(c.promesseMontant)}`}
                             pastille="promesse" couleur={couleurs.bleu} fond={couleurs.bleuClair} />
              ))}
            </>
          ) : null}
        </>
      ) : null}

      {onglet === 'NOUVEAUX' ? (
        <>
          <Text style={s.aide}>Retards de moins de 30 jours : encore recuperables avant le PAR 30.</Text>
          <Text style={s.sousTitre}>Tombes en retard cette semaine (1 a 7 j)</Text>
          {travail.nouveaux.length === 0 ? (
            <Text style={s.vide}>Aucun credit tombe en retard cette semaine.</Text>
          ) : travail.nouveaux.map((c) => (
            <LigneCredit key={cle(c)} c={c}
                         detail={`Impaye depuis ${retard(c)} j · ${montant(c.montantImpaye)}`}
                         pastille="nouveau" couleur={couleurs.ambre} fond={couleurs.ambreClair} />
          ))}
          {travail.recents.length > 0 ? (
            <>
              <Text style={s.sousTitre}>Depuis plus d'une semaine (8 a 29 j)</Text>
              {travail.recents.map((c) => (
                <LigneCredit key={cle(c)} c={c}
                             detail={`Impaye depuis ${retard(c)} j · ${montant(c.montantImpaye)}`}
                             pastille={`PAR 30 dans ${30 - retard(c)} j`}
                             couleur={couleurs.rouge} fond={couleurs.rougeClair} />
              ))}
            </>
          ) : null}
        </>
      ) : null}

      {onglet === 'ANCIENS' ? (
        <>
          <Text style={s.aide}>Retards de 30 jours et plus, par tranche, les plus gros impayes d'abord.</Text>
          {travail.anciens.length === 0 ? (
            <Text style={s.vide}>Aucun credit a 30 jours de retard ou plus.</Text>
          ) : travail.anciens.map((g) => (
            <View key={g.tranche.cle} style={{ gap: espaces.s }}>
              <Text style={[s.sousTitre, { color: g.tranche.texte }]}>
                {g.tranche.libelle} · {g.credits.length} credit{g.credits.length > 1 ? 's' : ''} · {montant(g.encours)}
              </Text>
              {g.credits.slice(0, 3).map((c) => (
                <LigneCredit key={cle(c)} c={c}
                             detail={`Impaye depuis ${retard(c)} j · ${montant(c.montantImpaye)}`}
                             pastille={`${retard(c)} j`} couleur={couleurRetard(c.joursRetard)} />
              ))}
            </View>
          ))}
          {travail.nbAnciens > 0 ? (
            <Link href="/portefeuille" asChild>
              <Pressable style={s.boutonSecondaire} accessibilityRole="button">
                <Text style={s.boutonSecondaireTexte}>Voir les {travail.nbAnciens} dans Portefeuille</Text>
              </Pressable>
            </Link>
          ) : null}
        </>
      ) : null}
    </ScrollView>
  );
}

function cle(c: CreditPortefeuille): string {
  return `${c.codAgencia}/${c.numCredito}`;
}

function LigneCredit({ c, detail, pastille, couleur, fond }: {
  c: CreditPortefeuille; detail: string; pastille: string; couleur: string; fond?: string;
}) {
  return (
    <Link href={{ pathname: '/credit/[cle]', params: { cle: `${c.codAgencia}-${c.numCredito}` } }} asChild>
      <Pressable style={s.ligne}>
        <View style={{ flex: 1 }}>
          <Text style={s.ligneNom} numberOfLines={1}>
            {c.nomClient ?? (c.codCliente ? `Membre ${c.codCliente}` : 'Membre inconnu')}
          </Text>
          <Text style={s.ligneDetail}>{detail}</Text>
        </View>
        <Text style={[s.pastille, { color: couleur },
                      fond ? { backgroundColor: fond, paddingHorizontal: espaces.s, paddingVertical: 2,
                               borderRadius: 8, overflow: 'hidden' } : null]}>
          {pastille}
        </Text>
      </Pressable>
    </Link>
  );
}

function Kpi({ libelle, valeur, detail, couleur, fond }: {
  libelle: string; valeur: string; detail: string; couleur: string; fond: string;
}) {
  return (
    <View style={[s.kpi, { backgroundColor: fond }]}>
      <Text style={[s.kpiLibelle, { color: couleur }]}>{libelle}</Text>
      <Text style={[s.kpiValeur, { color: couleur }]} numberOfLines={1} adjustsFontSizeToFit>{valeur}</Text>
      <Text style={s.kpiDetail} numberOfLines={2}>{detail}</Text>
    </View>
  );
}

function OngletBouton({ actif, libelle, surAppui }: { actif: boolean; libelle: string; surAppui: () => void }) {
  return (
    <Pressable accessibilityRole="tab" accessibilityState={{ selected: actif }} onPress={surAppui}
               style={[s.onglet, actif && s.ongletActif]}>
      <Text style={[s.ongletTexte, actif && s.ongletTexteActif]} numberOfLines={1}>{libelle}</Text>
    </Pressable>
  );
}

/**
 * Une tuile d'action. Le chiffre n'apparait que s'il est strictement positif : zero n'est pas
 * une information, c'est du bruit a cote de l'icone.
 */
function Tuile({ href, icone, libelle, compte, teinte }: {
  href: '/portefeuille' | '/dossiers' | '/agri' | '/reclamations' | '/synchronisation'
    | '/notifications';
  icone: React.ComponentProps<typeof Ionicons>['name'];
  libelle: string;
  compte: number;
  teinte: string;
}) {
  return (
    <Link href={href} asChild>
      <Pressable style={s.tuile} accessibilityRole="button"
                 accessibilityLabel={compte > 0 ? `${libelle}, ${compte} en attente` : libelle}>
        <View style={[s.tuileIcone, { backgroundColor: `${teinte}1A` }]}>
          <Ionicons name={icone} size={24} color={teinte} />
          {compte > 0 ? (
            <View style={[s.tuileBadge, { backgroundColor: teinte }]}>
              <Text style={s.tuileBadgeTexte}>{compte > 99 ? '99+' : compte}</Text>
            </View>
          ) : null}
        </View>
        <Text style={s.tuileLibelle} numberOfLines={2}>{libelle}</Text>
      </Pressable>
    </Link>
  );
}

const s = StyleSheet.create({
  page: { padding: espaces.l, gap: espaces.m, paddingBottom: espaces.xxl },
  enteteLigne: { flexDirection: 'row', alignItems: 'center', gap: espaces.m },
  entete: { gap: 2, flex: 1 },
  bonjour: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  nom: { fontSize: texte.titre, fontWeight: '600', color: couleurs.texte },
  lieu: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  bandeau: {
    flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between',
    backgroundColor: couleurs.vertClair, borderRadius: 12, padding: espaces.m, minHeight: 48,
  },
  bandeauTexte: { fontSize: texte.petit, color: couleurs.vert, flex: 1 },
  badge: {
    fontSize: texte.minuscule, fontWeight: '700', color: couleurs.ambre,
    backgroundColor: couleurs.ambreClair, paddingHorizontal: espaces.s,
    paddingVertical: 2, borderRadius: 8, overflow: 'hidden',
  },
  badgeCalme: { fontSize: texte.minuscule, color: couleurs.vert, fontWeight: '600' },
  compteurs: { flexDirection: 'row', gap: espaces.s },
  compteur: {
    flex: 1, backgroundColor: couleurs.surface, borderRadius: 14, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord, minHeight: 92, gap: espaces.xs,
  },
  compteurValeur: { fontSize: 28, fontWeight: '700' },
  compteurLibelle: { fontSize: texte.petit, color: '#3D4B44' },
  carte: {
    backgroundColor: couleurs.surface, borderRadius: 14, padding: espaces.l,
    borderWidth: 1, borderColor: couleurs.bord, gap: 2, minHeight: 48,
  },
  carteLibelle: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  carteValeur: { fontSize: texte.sousTitre + 1, fontWeight: '600', color: couleurs.texte },
  score: { fontSize: texte.petit, color: couleurs.vert, fontWeight: '600', marginTop: espaces.xs },
  aFermer: { fontSize: texte.minuscule, color: couleurs.ambre, fontWeight: '600', marginTop: espaces.xs },
  grille: { flexDirection: 'row', flexWrap: 'wrap', gap: espaces.s },
  tuile: {
    // Trois par rangee a 390 points, avec les deux interstices de 8 : (358 - 16) / 3.
    width: '31.5%', flexGrow: 1, minHeight: 104,
    backgroundColor: couleurs.surface, borderRadius: 14, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord, alignItems: 'center', gap: espaces.s,
  },
  tuileIcone: {
    width: 48, height: 48, borderRadius: 24, alignItems: 'center', justifyContent: 'center',
  },
  tuileBadge: {
    position: 'absolute', top: -4, right: -6, minWidth: 20, height: 20, borderRadius: 10,
    paddingHorizontal: 5, alignItems: 'center', justifyContent: 'center',
    borderWidth: 2, borderColor: couleurs.surface,
  },
  tuileBadgeTexte: { color: '#FFFFFF', fontSize: 11, fontWeight: '700' },
  tuileLibelle: { fontSize: texte.petit, fontWeight: '600', color: couleurs.texte, textAlign: 'center' },
  titreSection: { fontSize: texte.sousTitre, fontWeight: '600', color: couleurs.texte, marginTop: espaces.s },
  vide: { fontSize: texte.corps, color: couleurs.texteSecondaire },
  ligne: {
    flexDirection: 'row', alignItems: 'center', gap: espaces.m,
    backgroundColor: couleurs.surface, borderRadius: 12, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord, minHeight: 56,
  },
  ligneNom: { fontSize: texte.corps, fontWeight: '600', color: couleurs.texte },
  ligneDetail: { fontSize: texte.petit, color: couleurs.texteSecondaire, marginTop: 1 },
  pastille: { fontSize: texte.minuscule, fontWeight: '700' },
  carteTete: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline' },
  lienDetail: { fontSize: texte.minuscule, color: couleurs.vert, fontWeight: '600' },
  kpis: { flexDirection: 'row', gap: espaces.s, marginVertical: espaces.s },
  kpi: { flex: 1, borderRadius: 10, paddingVertical: espaces.s, paddingHorizontal: 10 },
  kpiLibelle: { fontSize: texte.minuscule, fontWeight: '600' },
  kpiValeur: { fontSize: 22, fontWeight: '700' },
  kpiDetail: { fontSize: texte.minuscule, color: '#3D4B44' },
  semaine: { flexDirection: 'row', justifyContent: 'space-between', marginTop: espaces.s },
  semaineTexte: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  semaineEcart: { fontSize: texte.minuscule, fontWeight: '700' },
  duo: { flexDirection: 'row', gap: espaces.s },
  petiteCarte: {
    flex: 1, backgroundColor: couleurs.surface, borderRadius: 14, padding: espaces.m,
    borderWidth: 1, borderColor: couleurs.bord, minHeight: 96, gap: espaces.xs,
  },
  petiteTitre: { fontSize: texte.petit, fontWeight: '600', color: couleurs.texte },
  petiteDetail: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  petiteAlerte: { fontSize: texte.minuscule, fontWeight: '600' },
  onglets: { flexDirection: 'row', gap: 4, backgroundColor: '#E4E8E1', borderRadius: 12, padding: 4 },
  onglet: { flex: 1, minHeight: 44, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  ongletActif: { backgroundColor: couleurs.surface },
  ongletTexte: { fontSize: texte.minuscule, fontWeight: '600', color: '#3D4B44' },
  ongletTexteActif: { color: couleurs.vert },
  aide: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  sousTitre: { fontSize: texte.petit, fontWeight: '600', color: couleurs.texte, marginTop: espaces.xs },
  boutonSecondaire: {
    minHeight: 44, borderRadius: 12, borderWidth: 1, borderColor: couleurs.vert,
    alignItems: 'center', justifyContent: 'center',
  },
  boutonSecondaireTexte: { fontSize: texte.petit, fontWeight: '600', color: couleurs.vert },
});
