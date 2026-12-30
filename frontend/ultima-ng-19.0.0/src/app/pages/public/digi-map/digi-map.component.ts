import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { AfterViewInit, Component, computed, DestroyRef, ElementRef, inject, OnDestroy, signal, ViewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { DropdownModule } from 'primeng/dropdown';
import { ProgressSpinnerModule } from 'primeng/progressspinner';
import * as L from 'leaflet';

interface ReseauPoint {
    id?: number;
    delegation: string;
    agence: string;
    pointVente?: string;
    nom: string;
    contact?: string;
    type: string;
    latitude?: number;
    longitude?: number;
    commune?: string; // deduite par point-dans-polygone
}

interface CommuneFeature {
    name: string;
    bbox: [number, number, number, number];
    geom: any;
}

@Component({
    selector: 'app-digi-map',
    standalone: true,
    imports: [CommonModule, FormsModule, RouterLink, DropdownModule, ProgressSpinnerModule],
    templateUrl: './digi-map.component.html',
    styleUrl: './digi-map.component.scss'
})
export class DigiMapComponent implements AfterViewInit, OnDestroy {
    @ViewChild('mapContainer', { static: true }) mapContainer!: ElementRef<HTMLDivElement>;

    readonly TYPES = ['PS', 'KIOSQUE', 'ABT', 'GUICHET', 'PART'];
    // Couleurs qui se distinguent aussi par leur clarte, pas seulement par leur teinte.
    readonly TYPE_COLORS: Record<string, string> = {
        PS: '#176B3A',
        KIOSQUE: '#2563EB',
        ABT: '#D97706',
        GUICHET: '#B42318',
        PART: '#7C3AED'
    };
    readonly TYPE_LABELS: Record<string, string> = {
        PS: 'Point de service',
        KIOSQUE: 'Kiosque',
        ABT: 'ABT',
        GUICHET: 'Guichet',
        PART: 'Partenaire'
    };

    /** En dessous de ce zoom, les points proches sont regroupes en cercles chiffres. */
    private static readonly ZOOM_DETAIL = 12;
    private static readonly MAILLE_PX = 64;

    // Filtres : des signaux, et des listes calculees (jamais de tableau cree dans un binding).
    searchTerm = signal('');
    selectedDelegation = signal<string | null>(null);
    selectedCommune = signal<string | null>(null);
    typeVisible = signal<Record<string, boolean>>({ ABT: true, PS: true, KIOSQUE: true, GUICHET: true, PART: true });
    selectedId = signal<number | null>(null);
    /** Message de la geolocalisation (refus, indisponible). */
    positionMessage = signal<string | null>(null);

    state = signal<{ points: ReseauPoint[]; loading: boolean }>({ points: [], loading: true });

    /** Points places sur la carte (coordonnees connues). */
    total = computed(() => this.state().points.filter((p) => p.latitude != null && p.longitude != null).length);

    delegationOptions = computed(() => {
        const delegations = Array.from(new Set(this.state().points.map((p) => p.delegation).filter(Boolean))).sort();
        return [{ label: 'Toutes les délégations', value: null as string | null }, ...delegations.map((d) => ({ label: d, value: d as string | null }))];
    });

    /** Communes presentes (dans la delegation choisie), pour le selecteur de zone. */
    communeOptions = computed(() => {
        const delegation = this.selectedDelegation();
        const communes = Array.from(
            new Set(
                this.state()
                    .points.filter((p) => (!delegation || p.delegation === delegation) && p.commune)
                    .map((p) => p.commune as string)
            )
        ).sort();
        return [{ label: 'Toutes les communes', value: null as string | null }, ...communes.map((c) => ({ label: c, value: c as string | null }))];
    });

    filteredPoints = computed(() => {
        const term = this.searchTerm().trim().toLowerCase();
        const delegation = this.selectedDelegation();
        const commune = this.selectedCommune();
        const visibles = this.typeVisible();
        return this.state().points.filter((p) => {
            if (delegation && p.delegation !== delegation) return false;
            if (commune && p.commune !== commune) return false;
            if (visibles[p.type] === false) return false;
            if (p.latitude == null || p.longitude == null) return false;
            if (term) {
                const hay = `${p.nom} ${p.agence} ${p.pointVente || ''} ${p.type} ${p.delegation} ${p.commune || ''} ${p.contact || ''}`.toLowerCase();
                if (!hay.includes(term)) return false;
            }
            return true;
        });
    });

    groupedByZone = computed(() => {
        const groups: Record<string, ReseauPoint[]> = {};
        this.filteredPoints().forEach((p) => {
            const z = p.commune || 'Hors commune';
            (groups[z] = groups[z] || []).push(p);
        });
        return Object.keys(groups)
            .sort()
            .map((zone) => ({ zone, points: groups[zone].sort((a, b) => a.nom.localeCompare(b.nom)) }));
    });

    /** Decompte par type, dans la delegation et la commune choisies. */
    countByType = computed(() => {
        const delegation = this.selectedDelegation();
        const commune = this.selectedCommune();
        const n: Record<string, number> = {};
        this.state().points.forEach((p) => {
            if (p.latitude == null || p.longitude == null) return;
            if ((!delegation || p.delegation === delegation) && (!commune || p.commune === commune)) n[p.type] = (n[p.type] || 0) + 1;
        });
        return n;
    });

    private map!: L.Map;
    private markersLayer = L.layerGroup();
    private communeLayer = L.layerGroup();
    private markerById: Record<number, L.Marker> = {};
    private positionMarker?: L.CircleMarker;
    private communeFeatures: CommuneFeature[] = [];

    private userService = inject(UserService);
    private http = inject(HttpClient);
    private destroyRef = inject(DestroyRef);

    ngAfterViewInit(): void {
        this.initMap();
        this.loadCommunes();
        this.loadPoints();
    }

    ngOnDestroy(): void {
        if (this.map) this.map.remove();
    }

    private initMap(): void {
        const guinea = L.latLngBounds(L.latLng(7.0, -15.5), L.latLng(12.9, -7.3));
        this.map = L.map(this.mapContainer.nativeElement, {
            center: [10.4, -11.3],
            zoom: 7,
            minZoom: 6,
            maxBounds: guinea,
            maxBoundsViscosity: 0.7
        });
        L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
            maxZoom: 19,
            attribution: '&copy; OpenStreetMap contributors'
        }).addTo(this.map);
        this.communeLayer.addTo(this.map); // sous les marqueurs
        this.markersLayer.addTo(this.map);
        // Le regroupement depend du zoom : on redessine a chaque changement, sans recadrer.
        this.map.on('zoomend', () => this.renderMarkers(false));
        setTimeout(() => this.map.invalidateSize(), 200);
    }

    // ── Chargement ──────────────────────────────────────────────────────────────
    private loadCommunes(): void {
        this.http
            .get<any>('/geo/guinea-communes.geojson')
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (fc) => {
                    this.communeFeatures = (fc?.features || [])
                        .filter((f: any) => f?.geometry && f?.properties?.name)
                        .map((f: any) => ({ name: f.properties.name, bbox: this.computeBbox(f.geometry), geom: f.geometry }));
                    this.assignCommunesIfReady();
                },
                error: () => {}
            });
    }

    private loadPoints(): void {
        this.state.update((s) => ({ ...s, loading: true }));
        this.userService
            .getReseauPoints$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response: IResponse) => {
                    const points: ReseauPoint[] = (response.data as any)?.points || [];
                    this.state.update((s) => ({ ...s, points, loading: false }));
                    this.assignCommunesIfReady();
                    this.renderMarkers();
                },
                error: () => this.state.update((s) => ({ ...s, points: [], loading: false }))
            });
    }

    /** Assigne la commune à chaque point dès que points ET géométries sont dispo. */
    private assignCommunesIfReady(): void {
        const pts = this.state().points;
        if (!this.communeFeatures.length || !pts.length) return;
        pts.forEach((p) => {
            if (p.latitude != null && p.longitude != null) {
                p.commune = this.findCommune(p.longitude, p.latitude) || 'Hors commune';
            }
        });
        this.state.update((s) => ({ ...s, points: [...s.points] })); // rafraîchit liste/options
    }

    // ── Point-dans-polygone ──────────────────────────────────────────────────────
    private findCommune(lng: number, lat: number): string | null {
        for (const c of this.communeFeatures) {
            const [minX, minY, maxX, maxY] = c.bbox;
            if (lng < minX || lng > maxX || lat < minY || lat > maxY) continue;
            if (this.geomContains(c.geom, lng, lat)) return c.name;
        }
        return null;
    }

    private geomContains(geom: any, lng: number, lat: number): boolean {
        if (geom.type === 'Polygon') return this.ringsContain(geom.coordinates, lng, lat);
        if (geom.type === 'MultiPolygon') return geom.coordinates.some((poly: any) => this.ringsContain(poly, lng, lat));
        return false;
    }

    /** Ray-casting even-odd sur tous les anneaux d'un polygone (gère les trous). */
    private ringsContain(rings: number[][][], lng: number, lat: number): boolean {
        let inside = false;
        for (const ring of rings) {
            for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
                const xi = ring[i][0], yi = ring[i][1], xj = ring[j][0], yj = ring[j][1];
                const intersect = yi > lat !== yj > lat && lng < ((xj - xi) * (lat - yi)) / (yj - yi) + xi;
                if (intersect) inside = !inside;
            }
        }
        return inside;
    }

    private computeBbox(geom: any): [number, number, number, number] {
        let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity;
        const scan = (coords: any): void => {
            if (typeof coords[0] === 'number') {
                const x = coords[0], y = coords[1];
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            } else {
                coords.forEach(scan);
            }
        };
        scan(geom.coordinates);
        return [minX, minY, maxX, maxY];
    }

    // ── Filtres / liste ──────────────────────────────────────────────────────────
    onSearch(term: string): void {
        this.searchTerm.set(term);
        this.renderMarkers();
    }

    onDelegationChange(delegation: string | null): void {
        this.selectedDelegation.set(delegation);
        this.selectedCommune.set(null);
        this.drawCommuneBoundary(null);
        this.renderMarkers();
    }

    onCommuneChange(commune: string | null): void {
        this.selectedCommune.set(commune);
        this.drawCommuneBoundary(commune);
        this.renderMarkers();
    }

    toggleType(type: string): void {
        this.typeVisible.update((v) => ({ ...v, [type]: !v[type] }));
        this.renderMarkers();
    }

    locatePoint(p: ReseauPoint): void {
        if (p.latitude == null || p.longitude == null || !this.map) return;
        this.selectedId.set(p.id ?? null);
        this.map.setView([p.latitude, p.longitude], 15, { animate: false });
        this.renderMarkers(false);
        const m = p.id != null ? this.markerById[p.id] : undefined;
        if (m) m.openPopup();
    }

    /** Centre la carte sur la position de l'appareil ; rien n'est envoye au serveur. */
    autourDeMoi(): void {
        this.positionMessage.set(null);
        if (!navigator.geolocation) {
            this.positionMessage.set('La localisation n’est pas disponible sur cet appareil.');
            return;
        }
        navigator.geolocation.getCurrentPosition(
            (position) => {
                const ici: L.LatLngExpression = [position.coords.latitude, position.coords.longitude];
                this.positionMarker?.remove();
                this.positionMarker = L.circleMarker(ici, { radius: 8, color: '#ffffff', weight: 3, fillColor: '#2563EB', fillOpacity: 1 })
                    .bindTooltip('Vous êtes ici')
                    .addTo(this.map);
                this.map.setView(ici, 13, { animate: false });
                this.renderMarkers(false);
            },
            () => this.positionMessage.set('Position indisponible : autorisez la localisation dans votre navigateur.'),
            { enableHighAccuracy: true, timeout: 10000 }
        );
    }

    /** Premier numero de telephone lisible dans le contact, pour le lien « Appeler ». */
    private telephone(contact?: string): string | null {
        const m = (contact || '').match(/\+?\d[\d .-]{7,}\d/);
        return m ? m[0].replace(/[ .-]/g, '') : null;
    }

    /** URL Google Maps en mode itinéraire : origine = position de l'appareil, destination = point. */
    itineraireUrl(p: ReseauPoint): string {
        return `https://www.google.com/maps/dir/?api=1&destination=${p.latitude},${p.longitude}&travelmode=driving`;
    }

    /** Ouvre la navigation (Google Maps / app de cartes) vers le point. */
    openItineraire(p: ReseauPoint, event?: Event): void {
        event?.stopPropagation();
        if (p.latitude == null || p.longitude == null) return;
        window.open(this.itineraireUrl(p), '_blank', 'noopener');
    }

    // ── Carte ────────────────────────────────────────────────────────────────────
    private drawCommuneBoundary(name: string | null): void {
        this.communeLayer.clearLayers();
        if (!name) return;
        this.communeFeatures
            .filter((c) => c.name === name)
            .forEach((c) => {
                L.geoJSON({ type: 'Feature', geometry: c.geom } as any, {
                    style: { color: '#176B3A', weight: 2, fillColor: '#F3C969', fillOpacity: 0.18 }
                }).addTo(this.communeLayer);
            });
    }

    /**
     * Dessine les points filtres. Sous le zoom de detail, ceux qui tombent dans la meme maille de
     * l'ecran sont regroupes en un cercle chiffre : 450 epingles a l'echelle du pays sont illisibles.
     */
    private renderMarkers(recadrer = true): void {
        if (!this.map) return;
        const pts = this.filteredPoints();
        if (recadrer && pts.length) {
            const bounds = L.latLngBounds(pts.map((p) => L.latLng(p.latitude!, p.longitude!)));
            this.map.fitBounds(bounds.pad(0.2), { maxZoom: 14, animate: false });
        }
        this.markersLayer.clearLayers();
        this.markerById = {};
        const zoom = this.map.getZoom();
        if (zoom >= DigiMapComponent.ZOOM_DETAIL) {
            pts.forEach((p) => this.poserLePoint(p));
            return;
        }
        const mailles = new Map<string, ReseauPoint[]>();
        pts.forEach((p) => {
            const px = this.map.project([p.latitude!, p.longitude!], zoom);
            const cle = `${Math.floor(px.x / DigiMapComponent.MAILLE_PX)}:${Math.floor(px.y / DigiMapComponent.MAILLE_PX)}`;
            const groupe = mailles.get(cle);
            if (groupe) groupe.push(p);
            else mailles.set(cle, [p]);
        });
        mailles.forEach((groupe) => {
            if (groupe.length === 1) {
                this.poserLePoint(groupe[0]);
                return;
            }
            const bounds = L.latLngBounds(groupe.map((p) => L.latLng(p.latitude!, p.longitude!)));
            const taille = groupe.length >= 30 ? 46 : groupe.length >= 10 ? 40 : 34;
            L.marker(bounds.getCenter(), {
                icon: L.divIcon({
                    className: 'reseau-groupe',
                    html: `<span style="width:${taille}px;height:${taille}px">${groupe.length}</span>`,
                    iconSize: [taille, taille],
                    iconAnchor: [taille / 2, taille / 2]
                }),
                title: `${groupe.length} points : zoomer`,
                keyboard: true
            })
                .on('click', () => this.map.fitBounds(bounds.pad(0.3), { maxZoom: 15 }))
                .addTo(this.markersLayer);
        });
    }

    private poserLePoint(p: ReseauPoint): void {
        const marker = L.marker([p.latitude!, p.longitude!], { icon: this.markerIcon(p.type), title: p.nom });
        marker.bindPopup(this.popupHtml(p));
        marker.on('popupopen', () => this.selectedId.set(p.id ?? null));
        marker.addTo(this.markersLayer);
        if (p.id != null) this.markerById[p.id] = marker;
    }

    private markerIcon(type: string): L.DivIcon {
        const color = this.TYPE_COLORS[type] || '#6b7280';
        return L.divIcon({
            className: 'reseau-pin',
            html: `<span style="background:${color}"></span>`,
            iconSize: [22, 22],
            iconAnchor: [11, 11],
            popupAnchor: [0, -12]
        });
    }

    private popupHtml(p: ReseauPoint): string {
        const color = this.TYPE_COLORS[p.type] || '#6b7280';
        const tel = this.telephone(p.contact);
        const lieu = [p.agence ? `Agence de ${this.escape(p.agence)}` : '', p.delegation ? `Délégation de ${this.escape(p.delegation)}` : ''].filter(Boolean).join(' · ');
        return `
            <div class="reseau-fiche">
              <span class="reseau-fiche-type" style="color:${color}">${this.escape(this.TYPE_LABELS[p.type] || p.type)}</span>
              <strong>${this.escape(p.nom)}</strong>
              <p>${lieu}${p.commune ? `<br>Commune : ${this.escape(p.commune)}` : ''}${p.contact ? `<br>${this.escape(p.contact)}` : ''}</p>
              <div class="reseau-fiche-actions">
                <a class="plein" href="${this.itineraireUrl(p)}" target="_blank" rel="noopener">Itinéraire</a>
                ${tel ? `<a href="tel:${tel}">Appeler</a>` : ''}
              </div>
            </div>`;
    }

    private escape(s?: string): string {
        if (!s) return '';
        return s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c] as string);
    }
}
