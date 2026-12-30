import { type Routes } from '@angular/router';

import { adminGuard } from './core/auth/admin.guard';
import { authGuard } from './core/auth/auth.guard';
import { customerAreaGuard } from './core/auth/customer-area.guard';
import { organizerGuard } from './core/auth/organizer.guard';
import { staffGuard } from './core/auth/staff.guard';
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
    loadComponent: () =>
      import('./features/admin/event-admin-page.component').then((m) => m.EventAdminPageComponent),
    title: 'TicketFlow — Console Organisateur',
  },
  {
    path: 'admin/events/new',
    canActivate: [organizerGuard],
    loadComponent: () =>
      import('./features/admin/event-editor.component').then((m) => m.EventEditorComponent),
    title: 'TicketFlow — Nouvel événement',
  },
  {
    path: 'admin/events/:id/edit',
    canActivate: [organizerGuard],
    loadComponent: () =>
      import('./features/admin/event-editor.component').then((m) => m.EventEditorComponent),
    title: 'TicketFlow — Modifier événement',
  },
  {
    path: 'admin/reports',
    canActivate: [organizerGuard],
    loadComponent: () =>
      import('./features/admin/reports-page.component').then((m) => m.ReportsPageComponent),
    title: 'TicketFlow — Rapports',
  },
  {
    path: 'admin/users',
    canActivate: [adminGuard],
    loadComponent: () =>
      import('./features/admin/admin-users-page.component').then((m) => m.AdminUsersPageComponent),
    title: 'TicketFlow — Comptes & Rôles',
  },
  {
    path: 'admin/ops',
    canActivate: [adminGuard],
    loadComponent: () =>
      import('./features/admin/admin-ops-page.component').then((m) => m.AdminOpsPageComponent),
    title: 'TicketFlow — Supervision & Audit',
  },
  {
    path: 'staff/scan',
    canActivate: [staffGuard],
    loadComponent: () =>
      import('./features/staff/staff-scan-page.component').then((m) => m.StaffScanPageComponent),
    title: 'TicketFlow — Contrôle Billets Staff',
  },
  {
    path: '**',
    redirectTo: 'catalog',
  },
];
