import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';

export interface ConfirmDialogData {
  title: string;
  message?: string;
  confirmLabel?: string;
  cancelLabel?: string;
  /** Use a red confirm button. */
  danger?: boolean;
  /** When present the dialog collects free text (e.g. a resolution note or escalation reason). */
  input?: {
    label: string;
    required?: boolean;
    maxLength?: number;
    placeholder?: string;
  };
}

export interface ConfirmDialogResult {
  /** The trimmed text, or '' when the dialog has no input. */
  text: string;
}

/** Closes with a ConfirmDialogResult when confirmed, or undefined when cancelled. */
@Component({
  selector: 'app-confirm-dialog',
  imports: [MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ data.title }}</h2>
    <mat-dialog-content>
      @if (data.message) {
        <p class="message">{{ data.message }}</p>
      }
      @if (data.input; as inp) {
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>{{ inp.label }}</mat-label>
          <textarea
            matInput
            rows="4"
            [maxlength]="inp.maxLength ?? 5000"
            [placeholder]="inp.placeholder ?? ''"
            [ngModel]="text()"
            (ngModelChange)="text.set($event)"
            [attr.aria-required]="inp.required ? 'true' : null"
            data-testid="confirm-dialog-input"
          ></textarea>
          @if (inp.required) {
            <mat-hint>Required</mat-hint>
          }
        </mat-form-field>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" (click)="ref.close()" data-testid="confirm-dialog-cancel">
        {{ data.cancelLabel ?? 'Cancel' }}
      </button>
      <button
        mat-flat-button
        type="button"
        [class.danger]="data.danger"
        [disabled]="!valid()"
        (click)="ref.close({ text: text().trim() })"
        data-testid="confirm-dialog-confirm"
      >
        {{ data.confirmLabel ?? 'Confirm' }}
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    .message { margin: 0 0 16px; white-space: pre-line; }
    .danger { --mat-button-filled-container-color: var(--mat-sys-error); --mat-button-filled-label-text-color: var(--mat-sys-on-error); }
    mat-dialog-content { min-width: min(420px, 80vw); }
  `,
})
export class ConfirmDialog {
  protected readonly data = inject<ConfirmDialogData>(MAT_DIALOG_DATA);
  protected readonly ref = inject<MatDialogRef<ConfirmDialog, ConfirmDialogResult>>(MatDialogRef);
  protected readonly text = signal('');

  protected valid(): boolean {
    const inp = this.data.input;
    return !inp?.required || this.text().trim().length > 0;
  }
}
