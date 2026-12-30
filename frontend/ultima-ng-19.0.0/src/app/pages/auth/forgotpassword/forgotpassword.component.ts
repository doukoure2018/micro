import { UserService } from '@/service/user.service';
import { getFormData } from '@/utils/fileutils';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule, NgForm } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';

@Component({
    selector: 'app-forgotpassword',
    imports: [RouterModule, FormsModule],
    templateUrl: './forgotpassword.component.html'
})
export class ForgotpasswordComponent {
    state = signal<{ loading: boolean; message: string | undefined; error: string | any }>({
        loading: false,
        message: undefined,
        error: undefined
    });

    private router = inject(Router);
    private destroyRef = inject(DestroyRef);
    private userService = inject(UserService);

    ngOnInit(): void {}

    closeMessage = () => this.state.set({ loading: false, message: undefined, error: undefined });

    resetPassword = (form: NgForm) => {
        this.state.set({ loading: true, message: undefined, error: undefined });
        this.userService
            .resetPassword$(getFormData(form.value, []))
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.state.set({ loading: false, message: response.message, error: undefined });
                },
                error: (error) => {
                    this.state.set({ loading: false, message: undefined, error: typeof error === 'string' ? error : 'L’envoi a échoué. Réessayez dans un instant.' });
                },
                complete: () => form.reset()
            });
    };

    backToLogin() {
        // La connexion se lance depuis l'accueil (bouton « Se connecter »).
        this.router.navigate(['/']);
    }
}
