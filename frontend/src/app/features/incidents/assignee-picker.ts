import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatAutocompleteModule, MatAutocompleteSelectedEvent } from '@angular/material/autocomplete';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { Subject, catchError, debounceTime, forkJoin, map, merge, of, switchMap } from 'rxjs';
import { UserApi } from '../../core/api/user.api';
import { AuthStore } from '../../core/auth/auth.store';
import { UserDto, UserRef } from '../../core/models';
import { UserAvatar } from '../../shared/user-avatar';

/** Assignee picker: shows the current assignee, "Assign to me", and an autocomplete over active agents and admins. */
@Component({
  selector: 'app-assignee-picker',
  imports: [ReactiveFormsModule, MatAutocompleteModule, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, UserAvatar],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="current" data-testid="assignee-current">
      @if (assignee(); as a) {
        <app-user-avatar [name]="a.fullName" [size]="28" />
        <div class="who">
          <span class="name">{{ a.fullName }}</span>
          <span class="muted email">{{ a.email }}</span>
        </div>
      } @else {
        <span class="muted">Unassigned</span>
      }
    </div>

    @if (!readonly()) {
      <div class="controls">
        <mat-form-field appearance="outline" subscriptSizing="dynamic" class="full-width">
          <mat-label>Assign to...</mat-label>
          <input
            matInput
            [formControl]="search"
            [matAutocomplete]="auto"
            (focus)="query$.next(search.value)"
            [disabled]="disabled()"
            autocomplete="off"
            data-testid="assignee-input"
          />
          <mat-autocomplete #auto="matAutocomplete" (optionSelected)="onSelected($event)" [displayWith]="noDisplay">
            @for (u of options(); track u.id) {
              <mat-option [value]="u" data-testid="assignee-option">
                {{ u.fullName }} <span class="muted">({{ u.role === 'ADMIN' ? 'Admin' : 'Agent' }})</span>
              </mat-option>
            } @empty {
              <mat-option disabled>No matching staff</mat-option>
            }
          </mat-autocomplete>
        </mat-form-field>
        <div class="buttons">
          @if (assignee()?.id !== me()) {
            <button mat-stroked-button type="button" [disabled]="disabled()" (click)="assign.emit(me())" data-testid="assign-to-me">
              <mat-icon aria-hidden="true">person_add</mat-icon> Assign to me
            </button>
          }
          @if (assignee()) {
            <button mat-button type="button" [disabled]="disabled()" (click)="assign.emit(null)" data-testid="unassign">Unassign</button>
          }
        </div>
      </div>
    }
  `,
  styles: `
    .current { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; min-height: 28px; }
    .who { display: flex; flex-direction: column; min-width: 0; }
    .name { font-weight: 600; }
    .email { font: var(--mat-sys-body-small); overflow: hidden; text-overflow: ellipsis; }
    .buttons { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
  `,
})
export class AssigneePicker {
  private readonly users = inject(UserApi);
  private readonly auth = inject(AuthStore);

  readonly assignee = input<UserRef | null>(null);
  readonly disabled = input(false);
  readonly readonly = input(false);
  /** Emits the new assignee id, or null to unassign. */
  readonly assign = output<number | null>();

  protected readonly me = computed(() => this.auth.userId() as number);
  protected readonly search = new FormControl<string | UserDto>('', { nonNullable: true });
  protected readonly query$ = new Subject<string | UserDto>();
  protected readonly noDisplay = () => '';

  protected readonly options = toSignal(
    merge(this.query$, this.search.valueChanges).pipe(
      debounceTime(250),
      switchMap((value) => {
        const q = typeof value === 'string' ? value.trim() : '';
        return forkJoin([
          this.users.list({ role: 'AGENT', q: q || undefined, active: true, size: 10 }),
          this.users.list({ role: 'ADMIN', q: q || undefined, active: true, size: 10 }),
        ]).pipe(
          map(([agents, admins]) => [...agents.content, ...admins.content]),
          catchError(() => of([] as UserDto[])),
        );
      }),
    ),
    { initialValue: [] as UserDto[] },
  );

  protected onSelected(e: MatAutocompleteSelectedEvent): void {
    const user = e.option.value as UserDto;
    this.search.setValue('', { emitEvent: false });
    this.assign.emit(user.id);
  }
}
