import { Injectable, effect, inject, signal, untracked } from '@angular/core';
import { Client, IMessage, StompSubscription } from '@stomp/stompjs';
import { Observable, Subject } from 'rxjs';
import { AuthStore } from '../auth/auth.store';
import { IncidentEvent, NotificationDto } from '../models';

export type ConnectionStatus = 'disconnected' | 'connecting' | 'connected';

export const MAX_RECONNECT_DELAY_MS = 30_000;

/** Exponential backoff: 1s, 2s, 4s ... capped at 30s. */
export function reconnectDelay(attempt: number): number {
  return Math.min(MAX_RECONNECT_DELAY_MS, 1000 * 2 ** Math.max(0, attempt));
}

export function brokerUrl(loc: Pick<Location, 'protocol' | 'host'> = window.location): string {
  return `${loc.protocol === 'https:' ? 'wss' : 'ws'}://${loc.host}/ws`;
}

/**
 * STOMP-over-WebSocket client. Connects when a user is signed in and
 * disconnects on logout. The Bearer token is refreshed in `beforeConnect`
 * so every (re)connect uses a current access token.
 *
 * Staff subscribe to `/topic/incidents`; everyone to `/user/queue/notifications`.
 */
@Injectable({ providedIn: 'root' })
export class RealtimeService {
  private readonly auth = inject(AuthStore);

  private client: Client | null = null;
  private subscriptions: StompSubscription[] = [];
  private attempts = 0;

  private readonly _status = signal<ConnectionStatus>('disconnected');
  readonly status = this._status.asReadonly();

  private readonly incidentSubject = new Subject<IncidentEvent>();
  private readonly notificationSubject = new Subject<NotificationDto>();
  readonly incidentEvents$: Observable<IncidentEvent> = this.incidentSubject.asObservable();
  readonly notifications$: Observable<NotificationDto> = this.notificationSubject.asObservable();

  constructor() {
    effect(() => {
      const userId = this.auth.userId();
      untracked(() => (userId === null ? this.disconnect() : this.connect()));
    });
  }

  connect(): void {
    if (this.client) return;
    this._status.set('connecting');
    const client = new Client({
      brokerURL: brokerUrl(),
      reconnectDelay: reconnectDelay(0),
      heartbeatIncoming: 10_000,
      heartbeatOutgoing: 10_000,
      beforeConnect: async (c) => {
        const token = await this.auth.ensureFreshToken();
        c.connectHeaders = token ? { Authorization: `Bearer ${token}` } : {};
        this._status.set('connecting');
      },
      onConnect: () => {
        this.attempts = 0;
        client.reconnectDelay = reconnectDelay(0);
        this.subscribe(client);
        this._status.set('connected');
      },
      onWebSocketClose: () => {
        this.subscriptions = [];
        if (this.client === client) {
          this._status.set('connecting');
          this.attempts += 1;
          client.reconnectDelay = reconnectDelay(this.attempts);
        }
      },
      onStompError: () => this._status.set('connecting'),
    });
    this.client = client;
    client.activate();
  }

  disconnect(): void {
    const client = this.client;
    this.client = null;
    this.subscriptions = [];
    this.attempts = 0;
    this._status.set('disconnected');
    if (client) void client.deactivate();
  }

  private subscribe(client: Client): void {
    this.subscriptions = [];
    if (this.auth.isStaff()) {
      this.subscriptions.push(
        client.subscribe('/topic/incidents', (msg) => this.dispatch(msg, this.incidentSubject)),
      );
    }
    this.subscriptions.push(
      client.subscribe('/user/queue/notifications', (msg) => this.dispatch(msg, this.notificationSubject)),
    );
  }

  private dispatch<T>(msg: IMessage, subject: Subject<T>): void {
    try {
      subject.next(JSON.parse(msg.body) as T);
    } catch {
      // Ignore malformed frames; the REST API remains the source of truth.
    }
  }
}
