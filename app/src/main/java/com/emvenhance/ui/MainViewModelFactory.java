package com.emvenhance.ui;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.terminal.PosTerminal;

public class MainViewModelFactory implements ViewModelProvider.Factory {

    private final PosTerminal terminal;
    private final CommunicationBehavior bank;

    public MainViewModelFactory(PosTerminal terminal, CommunicationBehavior bank) {
        this.terminal = terminal;
        this.bank = bank;
    }

    @NonNull
    @Override
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
        if (modelClass.isAssignableFrom(MainViewModel.class)) {
            return (T) new MainViewModel(terminal, bank);
        }
        throw new IllegalArgumentException("Unknown ViewModel: " + modelClass);
    }
}
