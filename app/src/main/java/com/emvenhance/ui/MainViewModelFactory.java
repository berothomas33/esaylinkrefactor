package com.emvenhance.ui;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.emvenhance.EmvEnhanceApp;

public class MainViewModelFactory implements ViewModelProvider.Factory {

    private final EmvEnhanceApp app;

    public MainViewModelFactory(EmvEnhanceApp app) {
        this.app = app;
    }

    @NonNull
    @Override
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
        if (modelClass.isAssignableFrom(MainViewModel.class)) {
            return (T) new MainViewModel(app);
        }
        throw new IllegalArgumentException("Unknown ViewModel: " + modelClass);
    }
}
