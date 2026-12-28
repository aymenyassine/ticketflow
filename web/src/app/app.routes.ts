import { type Routes } from '@angular/router';

import { authGuard } from './core/auth/auth.guard';
import { customerAreaGuard } from './core/auth/customer-area.guard';
import { organizerGuard } from './core/auth/organizer.guard';
import { EventAdminPageComponent } from './features/admin/event-admin-page.component';
import { EventEditorComponent } from './features/admin/event-editor.component';
import { ReportsPageComponent } from './features/admin/reports-page.component';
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
    path: 'login',
    loadComponent: () =>
      import('./features/customer/login.component').then((m) => m.LoginComponent),
    title: 'TicketFlow — Connexion',
  },
  {
    path: 'customer',
    canActivate: [customerAreaGuard],
    canActivateChild: [customerAreaGuard],
    loadComponent: () =>
      import('./features/customer/customer-area.component').then((m) => m.CustomerAreaComponent),
    loadChildren: () => import('./features/customer/customer.routes').then((m) => m.customerRoutes),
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
    path: 'admin/reports',
    canActivate: [organizerGuard],
    component: ReportsPageComponent,
    title: 'TicketFlow — Rapports',
  },
  {
    path: '**',
    redirectTo: 'catalog',
  },
];
