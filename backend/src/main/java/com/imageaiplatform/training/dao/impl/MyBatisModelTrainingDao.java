package com.imageaiplatform.training.dao.impl;
import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import com.imageaiplatform.training.domain.TrainingLineage;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
@Repository
public class MyBatisModelTrainingDao implements ModelTrainingDao {
    private final SqlSession session;
    public MyBatisModelTrainingDao(@Qualifier("appSqlSessionTemplate") SqlSession session){this.session=session;}
    @Override public List<com.imageaiplatform.training.domain.ModelCatalog.Choice> models(String id){return session.selectList("modelTraining.models",id);}
    @Override public List<Output> outputs(String id){return session.selectList("modelTraining.outputs",id);}
    @Override public void insert(Run value){session.insert("modelTraining.insert",value);}
    @Override public void insertInput(Input input){session.insert("modelTraining.insertInput",input);}
    @Override public List<Input> inputs(String id){return session.selectList("modelTraining.inputs",id);}
    @Override public Integer resolveInput(Map<String,Object> values){return session.update("modelTraining.resolveInput",values);}
    @Override public Integer update(Map<String,Object> value){return session.update("modelTraining.update",value);}
    @Override public Run run(String id){return session.selectOne("modelTraining.run",id);}
    @Override public Run lockRun(String id){return session.selectOne("modelTraining.lockRun",id);}
    @Override public Run byPipeline(String id){return session.selectOne("modelTraining.byPipeline",id);}
    @Override public List<Run> pending(List<String> waiting){return session.selectList("modelTraining.pending",waiting);}
    @Override public Integer claimPreparation(Map<String,Object> v){return session.update("modelTraining.claimPreparation",v);}
    @Override public Integer setImage(Map<String,Object> v){return session.update("modelTraining.setImage",v);}
    @Override public String lockMember(Run run){return session.selectOne("modelTraining.lockMember",run);}
    @Override public String trainingVersion(Run run){return session.selectOne("modelTraining.trainingVersion",run);}
    @Override public Integer linkPipeline(Map<String,Object> v){return session.update("modelTraining.linkPipeline",v);}
    @Override public Integer failPreparation(Map<String,Object> v){return session.update("modelTraining.failPreparation",v);}
    @Override public Item item(String id){return session.selectOne("modelTraining.item",id);}
    @Override public List<Item> list(String space){return session.selectList("modelTraining.list",space);}
    @Override public TrainingLineage.Pipeline lineagePipeline(Run run) { return session.selectOne("trainingLineage.lineagePipeline",run); }
    @Override public List<TrainingLineage.Stage> lineageStages(Run run) { return session.selectList("trainingLineage.lineageStages",run); }
    @Override public List<TrainingLineage.Processor> lineageProcessors(Run run) { return session.selectList("trainingLineage.lineageProcessors",run); }
    @Override public List<TrainingLineage.Attempt> lineageAttempts(Run run) { return session.selectList("trainingLineage.lineageAttempts",run); }
    @Override public List<TrainingLineage.Port> lineagePorts(Run run) { return session.selectList("trainingLineage.lineagePorts",run); }
}
