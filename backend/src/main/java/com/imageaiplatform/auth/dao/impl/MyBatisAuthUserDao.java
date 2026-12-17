package com.imageaiplatform.auth.dao.impl;

import com.imageaiplatform.auth.dao.AuthUserDao;
import com.imageaiplatform.auth.domain.AuthUser;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.stereotype.Repository;
import org.springframework.beans.factory.annotation.Qualifier;

@Repository
public class MyBatisAuthUserDao implements AuthUserDao {
    private static final String NAMESPACE = "authUser";
    private final SqlSession sqlSession;

    public MyBatisAuthUserDao(@Qualifier("appSqlSessionTemplate") SqlSession sqlSession) {
        this.sqlSession = sqlSession;
    }

    @Override
    public AuthUser findByUserId(String userId) {
        return sqlSession.selectOne(NAMESPACE + ".findByUserId", userId);
    }

    @Override
    public AuthUser findByUserKey(String userKey) {
        return sqlSession.selectOne(NAMESPACE + ".findByUserKey", userKey);
    }

    @Override
    public Boolean isDeveloper(String userKey) {
        return sqlSession.selectOne(NAMESPACE + ".isDeveloper", userKey);
    }

    @Override
    public String findTheme(String userKey) {
        return sqlSession.selectOne(NAMESPACE + ".findTheme", userKey);
    }

    @Override
    public void saveTheme(String userKey, String theme) {
        sqlSession.update(NAMESPACE + ".saveTheme", Map.of("userKey", userKey, "theme", theme));
    }
}
