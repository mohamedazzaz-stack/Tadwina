package app.polya.notes;

import android.content.Context;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;

/** Fingerprint / screen-lock gate for opening the whole app. */
final class AppLock {
    private AppLock() {}

    private static final int WITH_CREDENTIAL=BiometricManager.Authenticators.BIOMETRIC_WEAK|BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    private static final int BIOMETRIC_ONLY=BiometricManager.Authenticators.BIOMETRIC_WEAK;

    /** The strongest combination this phone supports, or 0 when nothing is set up. */
    static int authenticators(Context context) {
        BiometricManager manager=BiometricManager.from(context);
        if (manager.canAuthenticate(WITH_CREDENTIAL)==BiometricManager.BIOMETRIC_SUCCESS) return WITH_CREDENTIAL;
        if (manager.canAuthenticate(BIOMETRIC_ONLY)==BiometricManager.BIOMETRIC_SUCCESS) return BIOMETRIC_ONLY;
        return 0;
    }

    static boolean available(Context context) { return authenticators(context)!=0; }

    static BiometricPrompt.PromptInfo info(Context context,String title,String cancel) {
        int allowed=authenticators(context);
        BiometricPrompt.PromptInfo.Builder builder=new BiometricPrompt.PromptInfo.Builder()
            .setTitle(title).setAllowedAuthenticators(allowed);
        if ((allowed & BiometricManager.Authenticators.DEVICE_CREDENTIAL)==0) builder.setNegativeButtonText(cancel);
        return builder.build();
    }
}
