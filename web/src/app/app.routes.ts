import { type Routes } from '@angular/router';

import { CatalogPageComponent } from './features/catalog/catalog-page.component';
import { EventDetailComponent } from './features/catalog/event-detail.component';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    redirectTo: 'catalog',
  },
  {
    path: 'catalog',
    component: CatalogPageComponent,
    title: 'TicketFlow — Catalogue',
  },
  {
    path: 'events/:id',
    component: EventDetailComponent,
    title: 'TicketFlow — Détail événement',
  },
  {
    path: '**',
    redirectTo: 'catalog',
  },
];
