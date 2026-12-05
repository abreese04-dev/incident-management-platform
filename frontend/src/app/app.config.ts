import { provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { AuthStore } from './core/auth/auth.store';
import { authInterceptor } from './core/http/auth.interceptor';
import { errorInterceptor } from './core/http/error.interceptor';
import { routes } from './app.routes';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes, withComponentInputBinding()),
    // errorInterceptor is outermost so it only sees errors left after the auth interceptor's refresh+retry.
    provideHttpClient(withInterceptors([errorInterceptor, authInterceptor])),
    // Try to restore the session from the HttpOnly refresh cookie before the first navigation.
    provideAppInitializer(() => inject(AuthStore).restore()),
  ],
};
