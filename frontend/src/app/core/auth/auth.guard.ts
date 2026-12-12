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
 * Rôle ADMIN : attribué sur le client Keycloak « haller » (script/keycloak-setup.py), là où les
 * microservices le lisent (resource_access.haller). Le front se connecte avec un autre client
 * (cuvedesaulnes, chabeille) : on cherche donc le rôle sur haller, puis sur le client courant et dans
 * les rôles du realm. Ce n'est qu'un affichage : chaque service vérifie lui-même le rôle.
 */
export function estAdmin(keycloak: Keycloak): boolean {
  return keycloak.hasResourceRole('ADMIN', 'haller')
    || keycloak.hasResourceRole('ADMIN')
    || keycloak.hasRealmRole('ADMIN');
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
