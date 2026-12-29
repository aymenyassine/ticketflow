import { CustomerSettingsComponent } from './customer-settings.component';
import { NotificationsComponent, PaymentsComponent, PaymentDetailComponent } from './customer-activity.component';
import { Routes } from '@angular/router';
import { ProfileComponent } from './profile.component';
import { BookingComponent } from './booking.component';
import { PaymentComponent } from './payment.component';
import { HistoryComponent } from './history.component';
import { TicketListComponent, TicketDetailComponent } from './tickets.component';

export const customerRoutes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'history' },
  { path: 'settings', component: CustomerSettingsComponent, title: 'TicketFlow — Préférences' },
  { path: 'notifications', component: NotificationsComponent, title: 'TicketFlow — Notifications' },
  { path: 'payments', component: PaymentsComponent, title: 'TicketFlow — Paiements' },
  { path: 'payments/:id', component: PaymentDetailComponent, title: 'TicketFlow — Détail du paiement' },
  { path: 'profile', component: ProfileComponent, title: 'TicketFlow — Mon profil' },
  { path: 'reserve/:id', component: BookingComponent, title: 'TicketFlow — Réserver' },
  { path: 'payment/:id', component: PaymentComponent, title: 'TicketFlow — Paiement simulé' },
  { path: 'history', component: HistoryComponent, title: 'TicketFlow — Mes réservations' },
  { path: 'tickets', component: TicketListComponent, title: 'TicketFlow — Mes billets' },
  { path: 'tickets/:id', component: TicketDetailComponent, title: 'TicketFlow — Mon billet' },
];
