import { Routes } from '@angular/router';
import { authGuard, guestGuard, landingGuard, roleGuard } from './core/auth/guards';
import { Shell } from './layout/shell';

export const routes: Routes = [
  {
    path: 'login',
    canActivate: [guestGuard],
    title: 'Sign in | IMS',
    loadComponent: () => import('./features/auth/login').then((m) => m.Login),
  },
  {
    path: 'register',
    canActivate: [guestGuard],
    title: 'Create account | IMS',
    loadComponent: () => import('./features/auth/register').then((m) => m.Register),
  },
  {
    path: '',
    component: Shell,
    canActivate: [authGuard],
    children: [
      { path: '', pathMatch: 'full', canActivate: [landingGuard], children: [] },
      {
        path: 'dashboard',
        canActivate: [roleGuard(['ADMIN', 'AGENT'])],
        title: 'Dashboard | IMS',
        loadComponent: () => import('./features/dashboard/dashboard').then((m) => m.Dashboard),
      },
      {
        path: 'incidents',
        title: 'Incidents | IMS',
        loadComponent: () => import('./features/incidents/incident-list').then((m) => m.IncidentList),
      },
      {
        path: 'incidents/new',
        title: 'New incident | IMS',
        loadComponent: () => import('./features/incidents/incident-create').then((m) => m.IncidentCreate),
      },
      {
        path: 'incidents/:id',
        title: 'Incident | IMS',
        loadComponent: () => import('./features/incidents/incident-detail').then((m) => m.IncidentDetail),
      },
      {
        path: 'notifications',
        title: 'Notifications | IMS',
        loadComponent: () =>
          import('./features/notifications/notifications-page').then((m) => m.NotificationsPage),
      },
      {
        path: 'admin',
        canActivate: [roleGuard(['ADMIN'])],
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'users' },
          {
            path: 'users',
            title: 'Users | IMS',
            loadComponent: () => import('./features/admin/users').then((m) => m.AdminUsers),
          },
          {
            path: 'sla-policies',
            title: 'SLA policies | IMS',
            loadComponent: () => import('./features/admin/sla-policies').then((m) => m.AdminSlaPolicies),
          },
          {
            path: 'audit',
            title: 'Audit log | IMS',
            loadComponent: () => import('./features/admin/audit-log').then((m) => m.AdminAuditLog),
          },
        ],
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
