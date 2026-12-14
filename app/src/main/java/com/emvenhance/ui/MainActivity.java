package com.emvenhance.ui;

import android.content.Intent;
import android.os.Bundle;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.emvenhance.BuildConfig;
import com.emvenhance.DemoDevice;
import com.emvenhance.R;
import com.emvenhance.databinding.ActivityMainBinding;

public class MainActivity extends AppCompatActivity {

    private static final int PERMISSIONS_REQUEST = 1;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityMainBinding binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        String[] permissions = DemoDevice.requiredPermissions();
        if (permissions.length > 0) {
            requestPermissions(permissions, PERMISSIONS_REQUEST);
        }

        binding.modeLabel.setText(getString(R.string.vendor_label, BuildConfig.VENDOR));
        binding.btnStartTransaction.setOnClickListener(
                v -> startActivity(new Intent(this, AmountActivity.class)));
        binding.btnOnboarding.setOnClickListener(
                v -> startActivity(new Intent(this, OnboardingActivity.class)));
    }
}
