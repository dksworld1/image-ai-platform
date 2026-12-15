package com.imageaiplatform.inference.dao.impl;
import com.imageaiplatform.inference.dao.ModelInferenceDao;
import com.imageaiplatform.inference.domain.ModelInference.*;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
@Repository
public class MyBatisModelInferenceDao implements ModelInferenceDao {
    private final SqlSession session;
    public MyBatisModelInferenceDao(@Qualifier("appSqlSessionTemplate") SqlSession session) { this.session=session; }
    @Override public void insert(Run run) { session.insert("modelInference.insert",run); }
    @Override public void insertInput(Input input) { session.insert("modelInference.insertInput",input); }
    @Override public void update(Map<String,Object> values) { session.update("modelInference.update",values); }
    @Override public Run run(String id) { return session.selectOne("modelInference.run",id); }
    @Override public Item item(String id) { return session.selectOne("modelInference.item",id); }
    @Override public List<Item> list(String id) { return session.selectList("modelInference.list",id); }
    @Override public List<Input> inputs(String id) { return session.selectList("modelInference.inputs",id); }
}
