import { type Routes } from '@angular/router';

import { authGuard } from './core/auth/auth.guard';
import { organizerGuard } from './core/auth/organizer.guard';
import { EventAdminPageComponent } from './features/admin/event-admin-page.component';
import { EventEditorComponent } from './features/admin/event-editor.component';
import { CatalogPageComponent } from './features/catalog/catalog-page.component';
import { EventDetailComponent } from './features/catalog/event-detail.component';
import { BookingStateComponent } from './shared/booking-state/booking-state.component';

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
    path: 'bookings/:id',
    canActivate: [authGuard],
    component: BookingStateComponent,
    title: 'TicketFlow — État de la réservation',
  },
  {
    path: 'admin/events',
    canActivate: [organizerGuard],
    component: EventAdminPageComponent,
    title: 'TicketFlow — Console Organisateur',
  },
  {
    path: 'admin/events/new',
    canActivate: [organizerGuard],
    component: EventEditorComponent,
    title: 'TicketFlow — Nouvel événement',
  },
  {
    path: 'admin/events/:id/edit',
    canActivate: [organizerGuard],
    component: EventEditorComponent,
    title: 'TicketFlow — Modifier événement',
  },
  {
    path: '**',
    redirectTo: 'catalog',
  },
];
