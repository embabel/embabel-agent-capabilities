package com.embabel.sample.fridgetotable;

import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        WebView page = getBridge().getWebView();
        // The spoken recipe plays by itself once it is ready, long after the tap that asked for it. Capacitor's bridge
        // sets this too, but as its own default, not a documented setting: the page relies on it, so it is said here.
        page.getSettings().setMediaPlaybackRequiresUserGesture(false);
        // The phone's back button goes back a page in the app (from the results to the start), as the toolbar's does,
        // and leaves the app from the start. Without Capacitor's App plugin, Android would leave the app at once.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (page.canGoBack()) {
                    page.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            }
        });
    }
}
