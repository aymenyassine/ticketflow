import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { App } from './app';
import { routes } from './app.routes';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideRouter(routes)],
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(App);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it('should render TicketFlow shell header and router outlet', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.brand')?.getAttribute('aria-label')).toContain('TicketFlow');
    expect(compiled.querySelector('.brand__logo')?.getAttribute('src')).toBe('/ticketflow-logo.png');
    expect(compiled.querySelector('router-outlet')).not.toBeNull();
    expect(compiled.querySelector('.skip-link')?.textContent).toContain('Aller au contenu principal');
    expect(compiled.querySelector('.skip-link')?.getAttribute('href')).toBe('#main-content');
  });

  it('should expose public /catalog and /events/:id routes without authGuard', () => {
    const catalogRoute = routes.find((route) => route.path === 'catalog');
    const detailRoute = routes.find((route) => route.path === 'events/:id');
    expect(catalogRoute).toBeDefined();
    expect(detailRoute).toBeDefined();
    expect(catalogRoute?.canActivate).toBeUndefined();
    expect(detailRoute?.canActivate).toBeUndefined();
  });
});
