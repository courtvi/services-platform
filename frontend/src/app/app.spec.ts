import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideTranslateService } from '@ngx-translate/core';
import Keycloak from 'keycloak-js';
import { App } from './app';

/** Keycloak simulé : la vraie instance a besoin d'un serveur Keycloak. */
function keycloakSimule(connecte: boolean, rolesRealm: string[] = []): Partial<Keycloak> {
  return {
    authenticated: connecte,
    hasRealmRole: (role: string) => rolesRealm.includes(role),
    loadUserProfile: async () => ({ firstName: 'Vincent', username: 'vincent' }) as Keycloak['profile'] & object,
    login: async () => undefined,
    logout: async () => undefined
  };
}

async function creer(keycloak: Partial<Keycloak>) {
  await TestBed.configureTestingModule({
    imports: [App],
    providers: [provideRouter([]), provideTranslateService({ fallbackLang: 'fr' }), { provide: Keycloak, useValue: keycloak }]
  }).compileComponents();
  const fixture = TestBed.createComponent(App);
  await fixture.componentInstance.ngOnInit();
  fixture.detectChanges();
  return fixture;
}

describe('App', () => {
  it('se crée sans utilisateur connecté, sans menu d\'administration', async () => {
    const fixture = await creer(keycloakSimule(false));
    expect(fixture.componentInstance).toBeTruthy();
    expect(fixture.componentInstance.isLoggedIn()).toBe(false);
    expect(fixture.componentInstance.isAdmin()).toBe(false);
  });

  it('reconnaît un administrateur par le rôle ADMIN du realm', async () => {
    const fixture = await creer(keycloakSimule(true, ['ADMIN', 'CLIENT']));
    expect(fixture.componentInstance.isLoggedIn()).toBe(true);
    expect(fixture.componentInstance.isAdmin()).toBe(true);
    expect(fixture.componentInstance.username()).toBe('Vincent');
  });

  it('ne donne pas l\'administration à un simple client', async () => {
    const fixture = await creer(keycloakSimule(true, ['CLIENT']));
    expect(fixture.componentInstance.isAdmin()).toBe(false);
  });
});
