/**
 * Ce que le nom d'un produit SAF dit de sa nature.
 *
 * <p>La table des familles de produits de digi est vide en production (releve du 19/12/2026) :
 * le seul indice fiable est le libelle SAF. Est agricole tout produit dont le nom contient
 * « AGRICOLE » — CREDIT AGRICOLE SOLIDAIRE ORDINAIRE / RENTE, EQUIPEMENT, EXPLOITATION,
 * PRODUCTION, EXTENSION AGRICOLE, SEMENCIER PAFISEM… Les produits d'elevage ou de programme
 * (BOEUF PDABAD, STOCKAGE ET EMBOUCHE) n'en font pas partie : a ajouter ici si la Direction
 * le decide.</p>
 */
export function estAgricole(produit: string | null | undefined): boolean {
  if (!produit) return false;
  const nom = produit.normalize('NFD').replace(/[̀-ͯ]/g, '').toUpperCase();
  return nom.includes('AGRICOLE');
}
