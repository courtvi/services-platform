import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import Keycloak from 'keycloak-js';

export const authGuard: CanActivateFn = async () => {
  const keycloak = inject(Keycloak) as Keycloak;

  if (keycloak.authenticated) {
    return true;
  }

  await keycloak.login({ redirectUri: window.location.origin + '/boutiques' });
  return false;
};

/**
 * Rôle ADMIN : rôle du realm Keycloak lorrconnect (script/keycloak-setup.py), valable pour les deux
 * boutiques et lu de la même façon par les microservices (realm_access.roles). Ce n'est qu'un
 * affichage : chaque service vérifie lui-même le rôle.
 */
export function estAdmin(keycloak: Keycloak): boolean {
  return keycloak.hasRealmRole('ADMIN');
}

export const adminGuard: CanActivateFn = async (_route, state) => {
  const keycloak = inject(Keycloak) as Keycloak;
  const router = inject(Router);

  if (!keycloak.authenticated) {
    // Après la connexion, retour sur la page demandée (ex. /admin/devis), pas sur /commandes
    await keycloak.login({ redirectUri: window.location.origin + state.url });
    return false;
  }

  if (!estAdmin(keycloak)) {
    return router.createUrlTree(['/commandes']);
  }

  return true;
};
