import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatTableModule } from '@angular/material/table';
import { debounceTime, distinctUntilChanged } from 'rxjs';
import { UserApi, UpdateUserRequest } from '../../core/api/user.api';
import { AuthStore } from '../../core/auth/auth.store';
import { ROLES, ROLE_LABEL, Role, UserDto } from '../../core/models';
import { ToastService } from '../../core/toast.service';
import { EmptyState } from '../../shared/empty-state';
import { PageHeader } from '../../shared/page-header';
import { UserAvatar } from '../../shared/user-avatar';
import { CreateUserDialog } from './create-user-dialog';

@Component({
  selector: 'app-admin-users',
  imports: [
    DatePipe,
    ReactiveFormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatPaginatorModule,
    MatSelectModule,
    MatSlideToggleModule,
    MatTableModule,
    EmptyState,
    PageHeader,
    UserAvatar,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="page">
      <app-page-header title="Users" subtitle="Manage accounts, roles and access">
        <button mat-flat-button type="button" (click)="openCreate()" data-testid="create-user">
          <mat-icon aria-hidden="true">person_add</mat-icon> New user
        </button>
      </app-page-header>

      <section class="surface-card">
        <mat-form-field appearance="outline" subscriptSizing="dynamic" class="search">
          <mat-label>Search name or email</mat-label>
          <mat-icon matPrefix aria-hidden="true">search</mat-icon>
          <input matInput type="search" [formControl]="search" data-testid="user-search" />
        </mat-form-field>
      </section>

      <section class="surface-card list" aria-label="Users" [attr.aria-busy]="loading()">
        @if (!loading() && users().length === 0) {
          <app-empty-state icon="group_off" title="No users found" message="Try a different search." />
        } @else {
          <div class="table-wrap">
            <table mat-table [dataSource]="users()" data-testid="users-table">
              <ng-container matColumnDef="name">
                <th mat-header-cell *matHeaderCellDef>User</th>
                <td mat-cell *matCellDef="let u">
                  <span class="user"><app-user-avatar [name]="u.fullName" [size]="28" />
                    <span class="who"><span class="name">{{ u.fullName }}</span><span class="muted small">{{ u.email }}</span></span>
                  </span>
                </td>
              </ng-container>
              <ng-container matColumnDef="role">
                <th mat-header-cell *matHeaderCellDef>Role</th>
                <td mat-cell *matCellDef="let u">
                  <mat-form-field appearance="outline" subscriptSizing="dynamic" class="role-field">
                    <mat-label class="sr-only">Role for {{ u.fullName }}</mat-label>
                    <mat-select [value]="u.role" [disabled]="isSelf(u) || pendingId() === u.id" (selectionChange)="update(u, { role: $event.value })" [attr.data-testid]="'role-' + u.id">
                      @for (r of roles; track r) {
                        <mat-option [value]="r">{{ roleLabel[r] }}</mat-option>
                      }
                    </mat-select>
                  </mat-form-field>
                </td>
              </ng-container>
              <ng-container matColumnDef="active">
                <th mat-header-cell *matHeaderCellDef>Active</th>
                <td mat-cell *matCellDef="let u">
                  <mat-slide-toggle
                    [checked]="u.active"
                    [disabled]="isSelf(u) || pendingId() === u.id"
                    (change)="update(u, { active: $event.checked })"
                    [attr.aria-label]="(u.active ? 'Deactivate ' : 'Activate ') + u.fullName"
                    [attr.data-testid]="'active-' + u.id"
                  >{{ u.active ? 'Active' : 'Inactive' }}</mat-slide-toggle>
                </td>
              </ng-container>
              <ng-container matColumnDef="created">
                <th mat-header-cell *matHeaderCellDef>Created</th>
                <td mat-cell *matCellDef="let u">{{ u.createdAt | date: 'mediumDate' }}</td>
              </ng-container>
              <tr mat-header-row *matHeaderRowDef="columns"></tr>
              <tr mat-row *matRowDef="let row; columns: columns" data-testid="user-row"></tr>
            </table>
          </div>
        }
        <mat-paginator
          [length]="total()"
          [pageIndex]="pageIndex()"
          [pageSize]="pageSize()"
          [pageSizeOptions]="[10, 20, 50]"
          (page)="onPage($event)"
          aria-label="Select page of users"
        />
      </section>
    </div>
  `,
  styles: `
    .search { width: min(100%, 420px); }
    .list { padding: 0; overflow: hidden; }
    .table-wrap { overflow-x: auto; }
    table { width: 100%; }
    .user { display: inline-flex; align-items: center; gap: 10px; }
    .who { display: flex; flex-direction: column; }
    .name { font-weight: 600; }
    .small { font: var(--mat-sys-body-small); }
    .role-field { width: 150px; margin: 4px 0; }
  `,
})
export class AdminUsers {
  private readonly api = inject(UserApi);
  private readonly auth = inject(AuthStore);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);

  protected readonly columns = ['name', 'role', 'active', 'created'];
  protected readonly roles = ROLES;
  protected readonly roleLabel = ROLE_LABEL;

  protected readonly users = signal<UserDto[]>([]);
  protected readonly total = signal(0);
  protected readonly pageIndex = signal(0);
  protected readonly pageSize = signal(20);
  protected readonly loading = signal(true);
  protected readonly pendingId = signal<number | null>(null);
  protected readonly search = new FormControl('', { nonNullable: true });

  constructor() {
    this.load();
    this.search.valueChanges
      .pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed(inject(DestroyRef)))
      .subscribe(() => {
        this.pageIndex.set(0);
        this.load();
      });
  }

  protected isSelf(u: UserDto): boolean {
    return u.id === this.auth.userId();
  }

  protected onPage(e: PageEvent): void {
    this.pageIndex.set(e.pageIndex);
    this.pageSize.set(e.pageSize);
    this.load();
  }

  protected openCreate(): void {
    this.dialog
      .open<CreateUserDialog, void, UserDto>(CreateUserDialog)
      .afterClosed()
      .subscribe((created) => {
        if (created) {
          this.toast.success(`Created ${created.fullName}`);
          this.load();
        }
      });
  }

  protected update(user: UserDto, change: UpdateUserRequest): void {
    this.pendingId.set(user.id);
    this.api.update(user.id, change).subscribe({
      next: (updated) => {
        this.users.update((list) => list.map((u) => (u.id === updated.id ? updated : u)));
        this.pendingId.set(null);
        this.toast.success(`Updated ${updated.fullName}`);
      },
      error: () => {
        // Revert the optimistic control state by re-rendering from the server list.
        this.pendingId.set(null);
        this.users.update((list) => list.map((u) => ({ ...u })));
        this.load();
      },
    });
  }

  private load(): void {
    this.loading.set(true);
    this.api
      .list({ q: this.search.value.trim() || undefined, page: this.pageIndex(), size: this.pageSize() })
      .subscribe({
        next: (p) => {
          this.users.set(p.content);
          this.total.set(p.totalElements);
          this.loading.set(false);
        },
        error: () => this.loading.set(false),
      });
  }
}
