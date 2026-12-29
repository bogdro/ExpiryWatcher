/*
 * Copyright (C) 2026 Bogdan Drozdowski, bogdro (at) users . sourceforge . net
 * License: GNU General Public License, v3+
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package bogdrosoft.expirywatcher.ui.addedit;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.TextInputLayout;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;

import bogdrosoft.expirywatcher.R;
import bogdrosoft.expirywatcher.data.entity.Product;
import bogdrosoft.expirywatcher.databinding.ActivityAddEditBinding;
import bogdrosoft.expirywatcher.reminder.NotificationPermissionHelper;
import bogdrosoft.expirywatcher.scan.BarcodeScanHelper;
import bogdrosoft.expirywatcher.util.Constants;

public class AddEditActivity extends AppCompatActivity {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

    private static final String STATE_FIELDS_LOADED = "fields_loaded";
    private static final String STATE_TYPE = "type";
    private static final String STATE_UNIT = "unit";
    private static final String STATE_CONTAINER = "container";
    private static final String STATE_EXPIRY_DATE = "expiry_date";
    private static final String STATE_OPEN_DATE = "open_date";
    private static final String STATE_PREFILL_HINT_VISIBLE = "prefill_hint_visible";

    private ActivityAddEditBinding binding;
    private AddEditViewModel viewModel;

    private long productId = Constants.NO_PRODUCT_ID;
    @Nullable
    private Product currentProduct;
    @Nullable
    private LocalDate selectedExpiryDate;
    @Nullable
    private LocalDate selectedOpenDate;
    // Whether the product being edited/duplicated was already copied into the fields. That must
    // happen only once: the product is delivered again after the activity is recreated (e.g. on
    // rotation) and on each change in the database, which would overwrite the user's edits.
    private boolean fieldsLoaded;

    private final BarcodeScanHelper scanHelper = new BarcodeScanHelper(this, this::onBarcodeScanned);

    // Registered at construction time (required by the Activity Result API contract);
    // actually launched conditionally after the first successful save. NotificationHelper
    // re-checks the permission before posting either way, so a denial here is harmless.
    private final androidx.activity.result.ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(
                    new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                    granted -> { });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAddEditBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        fieldsLoaded = savedInstanceState != null && savedInstanceState.getBoolean(STATE_FIELDS_LOADED);

        // Saved and restored by hand instead (see onRestoreInstanceState()): the automatic way
        // sets the text with filtering on, which would leave only the matching entries in the
        // dropdown.
        binding.editType.setSaveEnabled(false);
        binding.editUnit.setSaveEnabled(false);
        binding.editContainer.setSaveEnabled(false);

        setSupportActionBar(binding.toolbar);
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        binding.editUnit.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1,
                getResources().getStringArray(R.array.default_units)));

        viewModel = new ViewModelProvider(this).get(AddEditViewModel.class);

        ArrayAdapter<String> typeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        binding.editType.setAdapter(typeAdapter);
        viewModel.getTypeNames().observe(this, names -> {
            typeAdapter.clear();
            typeAdapter.addAll(names);
            typeAdapter.notifyDataSetChanged();
        });

        ArrayAdapter<String> containerAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        binding.editContainer.setAdapter(containerAdapter);
        viewModel.getContainerNames().observe(this, names -> {
            containerAdapter.clear();
            containerAdapter.addAll(names);
            containerAdapter.notifyDataSetChanged();
        });

        productId = getIntent().getLongExtra(Constants.EXTRA_PRODUCT_ID, Constants.NO_PRODUCT_ID);
        if (productId == Constants.NO_PRODUCT_ID) {
            setTitle(R.string.title_add_product);
            selectedExpiryDate = null;
            long duplicateFromId = getIntent().getLongExtra(Constants.EXTRA_DUPLICATE_FROM_ID, Constants.NO_PRODUCT_ID);
            if (duplicateFromId != Constants.NO_PRODUCT_ID) {
                viewModel.loadProductForDuplicate(duplicateFromId).observe(this, this::populateFieldsForDuplicate);
            } else {
                binding.editQuantity.setText("1");
            }
        } else {
            setTitle(R.string.title_edit_product);
            viewModel.loadProduct(productId).observe(this, this::populateFields);
        }

        binding.editExpiryDate.setOnClickListener(v -> showDatePicker());
        binding.editOpenDate.setOnClickListener(v -> showOpenDatePicker());
        // The layout's built-in "clear_text" end icon only shows itself once the EditText has
        // focus, but edit_open_date is non-focusable (it opens a date picker on click instead of
        // a keyboard), so that icon would never appear. Using a custom end icon instead, with its
        // visibility driven manually from the field's text content.
        binding.layoutOpenDate.setEndIconVisible(false);
        binding.layoutOpenDate.setEndIconOnClickListener(v -> {
            selectedOpenDate = null;
            binding.editOpenDate.setText("");
        });
        binding.editOpenDate.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                // Also catches the field being cleared via the end icon itself, since that
                // doesn't go through showOpenDatePicker().
                if (s.length() == 0) {
                    selectedOpenDate = null;
                }
                binding.layoutOpenDate.setEndIconVisible(s.length() > 0);
            }
        });
        // The container field uses the same read-only exposed-dropdown pattern as the type
        // field (its own dropdown_menu end icon handles opening it on tap), with a start icon
        // added specifically for clearing it back to empty, since a container is optional.
        binding.layoutContainer.setStartIconVisible(false);
        binding.layoutContainer.setStartIconOnClickListener(v -> binding.editContainer.setText(""));
        binding.editContainer.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                binding.layoutContainer.setStartIconVisible(s.length() > 0);
            }
        });
        binding.buttonScan.setOnClickListener(v -> {
            hideKeyboardAndClearFocus();
            scanHelper.startScan();
        });
        binding.buttonDecreaseQuantity.setOnClickListener(v -> adjustQuantity(-1));
        binding.buttonIncreaseQuantity.setOnClickListener(v -> adjustQuantity(1));
        binding.buttonExpiryMinus1m.setOnClickListener(v -> adjustExpiryDate(d -> d.minusMonths(1)));
        binding.buttonExpiryToday.setOnClickListener(v -> adjustExpiryDate(d -> LocalDate.now()));
        binding.buttonExpiryPlus1m.setOnClickListener(v -> adjustExpiryDate(d -> d.plusMonths(1)));
        binding.buttonExpiryPlus3m.setOnClickListener(v -> adjustExpiryDate(d -> d.plusMonths(3)));
        binding.buttonExpiryPlus1y.setOnClickListener(v -> adjustExpiryDate(d -> d.plusYears(1)));
        binding.buttonSave.setOnClickListener(v -> onSaveClicked());
    }

    // The plain text fields are saved and restored by the framework; only the rest is done here.
    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_FIELDS_LOADED, fieldsLoaded);
        outState.putString(STATE_TYPE, binding.editType.getText().toString());
        outState.putString(STATE_UNIT, binding.editUnit.getText().toString());
        outState.putString(STATE_CONTAINER, binding.editContainer.getText().toString());
        outState.putString(STATE_EXPIRY_DATE, selectedExpiryDate != null ? selectedExpiryDate.toString() : null);
        outState.putString(STATE_OPEN_DATE, selectedOpenDate != null ? selectedOpenDate.toString() : null);
        outState.putBoolean(STATE_PREFILL_HINT_VISIBLE,
                binding.textBarcodePrefillHint.getVisibility() == View.VISIBLE);
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        binding.editType.setText(savedInstanceState.getString(STATE_TYPE), false);
        binding.editUnit.setText(savedInstanceState.getString(STATE_UNIT), false);
        binding.editContainer.setText(savedInstanceState.getString(STATE_CONTAINER), false);
        String expiryDate = savedInstanceState.getString(STATE_EXPIRY_DATE);
        selectedExpiryDate = expiryDate != null ? LocalDate.parse(expiryDate) : null;
        String openDate = savedInstanceState.getString(STATE_OPEN_DATE);
        selectedOpenDate = openDate != null ? LocalDate.parse(openDate) : null;
        binding.textBarcodePrefillHint.setVisibility(
                savedInstanceState.getBoolean(STATE_PREFILL_HINT_VISIBLE) ? View.VISIBLE : View.GONE);
    }

    /**
     * The expiry-date field and the scan button are not text inputs, so tapping them doesn't
     * naturally move focus (and hide the keyboard) away from whichever EditText was focused
     * beforehand. Called explicitly before acting on either.
     */
    private void hideKeyboardAndClearFocus() {
        View focused = getCurrentFocus();
        if (focused == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
        focused.clearFocus();
    }

    private void populateFields(@Nullable Product product) {
        if (product == null) {
            return;
        }
        currentProduct = product;
        if (fieldsLoaded) {
            return;
        }
        fieldsLoaded = true;
        binding.editName.setText(product.name);
        binding.editType.setText(product.type, false);
        binding.editQuantity.setText(String.valueOf(product.quantity));
        binding.editUnit.setText(product.unit, false);
        binding.editContainer.setText(product.container != null ? product.container : "", false);
        binding.editBarcode.setText(product.barcode);
        binding.editNotes.setText(product.notes);
        selectedExpiryDate = product.expiryDate;
        binding.editExpiryDate.setText(product.expiryDate.format(DATE_FORMATTER));
        selectedOpenDate = product.openDate;
        binding.editOpenDate.setText(product.openDate != null ? product.openDate.format(DATE_FORMATTER) : "");
        invalidateOptionsMenu();
    }

    /**
     * Prefills a new product from an existing one for the "Duplicate" action. Everything is
     * copied, including the barcode, except the open date: that's specific to the physical
     * item being duplicated, so it's left empty for the new one to be opened fresh.
     */
    private void populateFieldsForDuplicate(@Nullable Product product) {
        if (product == null || fieldsLoaded) {
            return;
        }
        fieldsLoaded = true;
        binding.editName.setText(product.name);
        binding.editType.setText(product.type, false);
        binding.editQuantity.setText(String.valueOf(product.quantity));
        binding.editUnit.setText(product.unit, false);
        binding.editContainer.setText(product.container != null ? product.container : "", false);
        binding.editBarcode.setText(product.barcode);
        binding.editNotes.setText(product.notes);
        selectedExpiryDate = product.expiryDate;
        binding.editExpiryDate.setText(product.expiryDate.format(DATE_FORMATTER));
    }

    private void showDatePicker() {
        hideKeyboardAndClearFocus();
        LocalDate seed = selectedExpiryDate != null ? selectedExpiryDate : LocalDate.now();
        new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            selectedExpiryDate = LocalDate.of(year, month + 1, dayOfMonth);
            binding.editExpiryDate.setText(selectedExpiryDate.format(DATE_FORMATTER));
        }, seed.getYear(), seed.getMonthValue() - 1, seed.getDayOfMonth()).show();
    }

    private void showOpenDatePicker() {
        hideKeyboardAndClearFocus();
        LocalDate seed = selectedOpenDate != null ? selectedOpenDate : LocalDate.now();
        new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            selectedOpenDate = LocalDate.of(year, month + 1, dayOfMonth);
            binding.editOpenDate.setText(selectedOpenDate.format(DATE_FORMATTER));
        }, seed.getYear(), seed.getMonthValue() - 1, seed.getDayOfMonth()).show();
    }

    private void onBarcodeScanned(String barcode) {
        binding.editBarcode.setText(barcode);
        viewModel.lookupBarcodeDefaults(barcode, defaults -> {
            if (defaults == null) {
                binding.textBarcodePrefillHint.setVisibility(android.view.View.GONE);
                return;
            }
            binding.editName.setText(defaults.name);
            binding.editType.setText(defaults.type, false);
            binding.editQuantity.setText(String.valueOf(defaults.quantity));
            binding.editUnit.setText(defaults.unit, false);
            binding.textBarcodePrefillHint.setVisibility(android.view.View.VISIBLE);
        });
    }

    private void adjustQuantity(int delta) {
        int quantity;
        try {
            quantity = Integer.parseInt(text(binding.editQuantity));
        } catch (NumberFormatException e) {
            quantity = 0;
        }
        quantity = Math.max(0, quantity + delta);
        binding.editQuantity.setText(String.valueOf(quantity));
        binding.editQuantity.setSelection(binding.editQuantity.getText().length());
        binding.layoutQuantity.setError(null);
    }

    /**
     * Adjusts the expiry-date field only (no other side effect, no saving). Applied to the
     * currently displayed date if one is set, otherwise to today.
     */
    private void adjustExpiryDate(java.util.function.UnaryOperator<LocalDate> adjustment) {
        LocalDate base = selectedExpiryDate != null ? selectedExpiryDate : LocalDate.now();
        selectedExpiryDate = adjustment.apply(base);
        binding.editExpiryDate.setText(selectedExpiryDate.format(DATE_FORMATTER));
    }

    private void onSaveClicked() {
        String name = text(binding.editName);
        String type = text(binding.editType);
        String unit = text(binding.editUnit);
        String container = text(binding.editContainer);
        String quantityText = text(binding.editQuantity);
        String barcode = text(binding.editBarcode);
        String notes = text(binding.editNotes);

        if (name.isEmpty()) {
            showError(binding.layoutName, R.string.error_name_required);
            return;
        }
        binding.layoutName.setError(null);

        if (type.isEmpty()) {
            showError(binding.layoutType, R.string.error_type_required);
            return;
        }
        binding.layoutType.setError(null);

        int quantity;
        try {
            quantity = Integer.parseInt(quantityText);
            if (quantity < 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            showError(binding.layoutQuantity, R.string.error_quantity_invalid);
            return;
        }
        binding.layoutQuantity.setError(null);

        if (selectedExpiryDate == null) {
            showError(binding.layoutExpiryDate, R.string.error_expiry_required);
            return;
        }
        binding.layoutExpiryDate.setError(null);

        boolean isNew = viewModel.isNew();
        Product product = isNew || currentProduct == null ? new Product() : currentProduct;
        product.name = name;
        product.type = type;
        product.quantity = quantity;
        product.unit = unit;
        product.container = container.isEmpty() ? null : container;
        product.expiryDate = selectedExpiryDate;
        product.openDate = selectedOpenDate;
        product.barcode = barcode.isEmpty() ? null : barcode;
        product.notes = notes.isEmpty() ? null : notes;

        viewModel.save(product);

        if (isNew && NotificationPermissionHelper.shouldRequest(this)) {
            NotificationPermissionHelper.markAsked(this);
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        }

        finish();
    }

    /**
     * Shows the error and scrolls to its field, which may be off the screen: Save can be tapped
     * both in the toolbar and below the last field.
     */
    private void showError(TextInputLayout layout, @StringRes int message) {
        layout.setError(getString(message));
        // Posted, so that the height already includes the error text.
        layout.post(() -> layout.requestRectangleOnScreen(
                new Rect(0, 0, layout.getWidth(), layout.getHeight())));
    }

    private static String text(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString().trim();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_add_edit, menu);
        // Only a product that's already saved can be duplicated or deleted.
        boolean isSaved = !viewModel.isNew();
        menu.findItem(R.id.action_duplicate).setVisible(isSaved);
        menu.findItem(R.id.action_delete).setVisible(isSaved);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_save) {
            onSaveClicked();
            return true;
        } else if (item.getItemId() == R.id.action_delete) {
            confirmDelete();
            return true;
        } else if (item.getItemId() == R.id.action_duplicate) {
            duplicateProduct();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void duplicateProduct() {
        // Closing this edit screen now (rather than after the duplicate is saved) means Save
        // on the duplicate screen returns straight to the main list, since going back to
        // editing the original product isn't a place the user is likely to want after this.
        Intent intent = new Intent(this, AddEditActivity.class);
        intent.putExtra(Constants.EXTRA_DUPLICATE_FROM_ID, productId);
        startActivity(intent);
        finish();
    }

    private void confirmDelete() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_delete_title)
                .setMessage(R.string.dialog_delete_message)
                .setPositiveButton(R.string.action_delete, (d, which) -> {
                    if (currentProduct != null) {
                        viewModel.delete(currentProduct);
                    }
                    finish();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(ContextCompat.getColor(this, R.color.delete_color));
    }
}
