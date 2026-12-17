package com.pax.bizentity.db.helper;

import com.emvenhance.core.util.EasyLog;
import com.pax.bizentity.db.dao.DaoSession;
import com.pax.bizentity.entity.TransData;
import com.pax.commonlib.utils.LogUtils;
import com.pax.configservice.impl.EmvParamService;
import java.util.List;
import org.greenrobot.greendao.AbstractDao;
import org.greenrobot.greendao.database.Database;
import org.greenrobot.greendao.query.QueryBuilder;

public class BaseDaoHelper<T> {
    protected static final String TAG = "BaseDaoHelper";
    private final Class<T> entityClass;

    public BaseDaoHelper(Class<T> entityClass) {
        this.entityClass = entityClass;
    }

    /**
     * The last database error on this thread: every write here catches its exception and only
     * returns false, so a caller that needs the reason (the EMV parameter update) reads it here.
     */
    private static final ThreadLocal<String> LAST_ERROR = new ThreadLocal<>();

    public static void clearLastError() {
        LAST_ERROR.remove();
    }

    @androidx.annotation.Nullable
    public static String lastError() {
        return LAST_ERROR.get();
    }

    /** A write failed: kept for {@link #lastError()} and logged (PAX's LogUtils is debug-only). */
    private void onError(Exception e) {
        String what = entityClass.getSimpleName() + ": " + e.getClass().getSimpleName()
                + (e.getMessage() != null ? " " + e.getMessage() : "");
        LAST_ERROR.set(what);
        EasyLog.e("P", "PAX", "db " + what, e);
    }

    static DaoSession getDaoSession() {
        DaoManager.getInstance().init();
        return DaoManager.getInstance().getDaoSession();
    }

    protected final AbstractDao<T, Long> getDao() {
        return (AbstractDao<T, Long>) getDaoSession().getDao(entityClass);
    }

    protected final QueryBuilder<T> getNoSessionQuery() {
        AbstractDao<T, Long> dao = getDao();
        dao.detachAll();
        return dao.queryBuilder();
    }

    protected final Database getDatabase() {
        return getDao().getDatabase();
    }

    protected void notifyChanged() {
        if (entityClass != TransData.class) {
            EmvParamService.onDataChanged();
        }
    }

    public final boolean insert(T entity) {
        boolean success;
        try {
            long insert = this.getDao().insertOrReplace(entity);
            success = (int) insert != -1;
            if (success) {
                notifyChanged();
            }
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }
        return success;
    }

    public final boolean insert(List<T> entityList) {
        boolean success;
        try {
            this.getDao().insertOrReplaceInTx(entityList);
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }

        return success;
    }

    public final boolean update(T entity) {
        boolean success;
        try {
            this.getDao().update(entity);
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }

        return success;
    }

    public final boolean update(List<T> entityList) {
        boolean success;
        try {
            this.getDao().updateInTx(entityList);
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }

        return success;
    }

    public final boolean delete(T entity) {
        boolean success;
        try {
            this.getDao().delete(entity);
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }

        return success;
    }

    public final boolean deleteAll() {
        boolean success;
        try {
            this.getDao().deleteAll();
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }
        return success;
    }

    public final boolean deleteByKey(long key) {
        boolean success;
        try {
            this.getDao().deleteByKey(key);
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }

        return success;
    }

    public final boolean deleteEntities(List<T> entityList) {
        boolean success;
        try {
            this.getDao().deleteInTx(entityList);
            success = true;
            notifyChanged();
        } catch (Exception e) {
            LogUtils.e(TAG, e);
            onError(e);
            success = false;
        }
        return success;
    }

    public final T loadByRowId(long rowId) {
        return this.getDao().loadByRowId(rowId);
    }

    public final List<T> loadAll() {
        return this.getDao().loadAll();
    }
}
