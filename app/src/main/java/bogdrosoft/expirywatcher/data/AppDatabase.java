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

package bogdrosoft.expirywatcher.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.TypeConverters;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import bogdrosoft.expirywatcher.data.dao.BarcodeDefaultsDao;
import bogdrosoft.expirywatcher.data.dao.ContainerDao;
import bogdrosoft.expirywatcher.data.dao.ProductDao;
import bogdrosoft.expirywatcher.data.dao.ProductTypeDao;
import bogdrosoft.expirywatcher.data.entity.BarcodeDefaults;
import bogdrosoft.expirywatcher.data.entity.Container;
import bogdrosoft.expirywatcher.data.entity.Product;
import bogdrosoft.expirywatcher.data.entity.ProductType;
import bogdrosoft.expirywatcher.util.Constants;

@Database(entities = {Product.class, BarcodeDefaults.class, ProductType.class, Container.class}, version = AppDatabase.VERSION, exportSchema = false)
@TypeConverters(Converters.class)
public abstract class AppDatabase extends RoomDatabase {

    public static final int VERSION = 6;

    // The oldest version with an unbroken chain of migrations (below) up to VERSION. Opening
    // anything older, or newer than VERSION, triggers the destructive fallback, so
    // DbImportManager rejects such files up front. Raise this only if migrations are dropped;
    // bumping VERSION without adding a migration means raising this to the new VERSION.
    public static final int OLDEST_MIGRATABLE_VERSION = 5;

    private static volatile AppDatabase instance;

    // Just a new nullable column, so an in-place migration (rather than the usual destructive
    // fallback) is both trivial and worthwhile here: unlike earlier schema bumps, this one has
    // real user data to lose (including a manually migrated import), and ALTER TABLE ADD COLUMN
    // is a cheap, well-supported SQLite operation for exactly this case.
    private static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE products ADD COLUMN notes TEXT");
        }
    };

    public static final ExecutorService databaseWriteExecutor = Executors.newFixedThreadPool(2);

    // Also reused by ProductRepository.deleteAllData() to re-seed types/containers after a
    // full data wipe, so this is the single source of truth for the default lists.
    public static final String[] DEFAULT_TYPE_NAMES = {"Grocery", "Medicine", "Dairy", "Household", "Documents", "Other"};
    public static final String[] DEFAULT_CONTAINER_NAMES = {"Fridge", "Freezer", "Pantry", "Medicine cabinet"};

    public abstract ProductDao productDao();

    public abstract BarcodeDefaultsDao barcodeDefaultsDao();

    public abstract ProductTypeDao productTypeDao();

    public abstract ContainerDao containerDao();

    public static AppDatabase getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (AppDatabase.class) {
                if (instance == null) {
                    instance = build(context);
                }
            }
        }
        return instance;
    }

    private static AppDatabase build(Context context) {
        // TRUNCATE (not the WAL default) keeps the on-disk file a complete, single-file
        // snapshot at all times, which is what makes straightforward file-copy export/import
        // safe without a manual WAL checkpoint step.
        return Room.databaseBuilder(context.getApplicationContext(), AppDatabase.class, Constants.DATABASE_NAME)
                .setJournalMode(JournalMode.TRUNCATE)
                .addMigrations(MIGRATION_5_6)
                // Falls back to recreating the db for any version jump without its own
                // migration above (there was no prior release to preserve data for until now).
                .fallbackToDestructiveMigration()
                .addCallback(new Callback() {
                    // Seed the default types/containers only when their tables were just created,
                    // not on every open: otherwise the defaults which the user deleted or renamed
                    // would come back. "Just created" means a brand-new file (onCreate()) or
                    // fallbackToDestructiveMigration() recreating the tables of an existing one,
                    // which doesn't go through onCreate(). The latter's callback fires after the
                    // old tables are dropped but before the new ones exist, so the inserting
                    // itself has to wait until onOpen(), which always follows.
                    private boolean seedNeeded;

                    @Override
                    public void onCreate(@NonNull SupportSQLiteDatabase db) {
                        super.onCreate(db);
                        seedNeeded = true;
                    }

                    @Override
                    public void onDestructiveMigration(@NonNull SupportSQLiteDatabase db) {
                        super.onDestructiveMigration(db);
                        seedNeeded = true;
                    }

                    @Override
                    public void onOpen(@NonNull SupportSQLiteDatabase db) {
                        super.onOpen(db);
                        if (!seedNeeded) {
                            return;
                        }
                        seedNeeded = false;
                        for (String name : DEFAULT_TYPE_NAMES) {
                            ContentValues values = new ContentValues();
                            values.put("name", name);
                            db.insert("product_types", SQLiteDatabase.CONFLICT_IGNORE, values);
                        }
                        for (String name : DEFAULT_CONTAINER_NAMES) {
                            ContentValues values = new ContentValues();
                            values.put("name", name);
                            db.insert("containers", SQLiteDatabase.CONFLICT_IGNORE, values);
                        }
                    }
                })
                .build();
    }

    /**
     * Closes and drops the cached instance so the database file on disk can be safely
     * replaced (import) or inspected externally. The next {@link #getInstance(Context)}
     * call reopens a fresh instance.
     */
    public static synchronized void closeInstance() {
        if (instance != null) {
            instance.close();
            instance = null;
        }
    }
}
