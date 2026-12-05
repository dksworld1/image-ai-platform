package com.imageaiplatform.stage.dao.impl;

import com.imageaiplatform.stage.dao.ProcessorManifestDao;
import com.imageaiplatform.stage.domain.ProcessorManifest.Registration;
import com.imageaiplatform.stage.domain.ProcessorManifest.PortRegistration;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisProcessorManifestDao implements ProcessorManifestDao {
    private final SqlSession session;
    public MyBatisProcessorManifestDao(@Qualifier("appSqlSessionTemplate") SqlSession session){this.session=session;}
    @Override public String lockWorkspace(String id){return session.selectOne("processorManifest.lockWorkspace",id);}
    @Override public String family(String space,String family){return session.selectOne("processorManifest.family",Map.of("workspaceId",space,"familyId",family));}
    @Override public Boolean moduleExists(String space,String module){return session.selectOne("processorManifest.moduleExists",Map.of("workspaceId",space,"moduleId",module));}
    @Override public Boolean versionExists(String processor,String version){return session.selectOne("processorManifest.versionExists",Map.of("processorId",processor,"moduleVersion",version));}
    @Override public Integer nextVersion(String processor){return session.selectOne("processorManifest.nextVersion",processor);}
    @Override public void insertProcessor(Registration value){session.insert("processorManifest.insertProcessor",value);}
    @Override public void updateProcessor(Registration value){session.update("processorManifest.updateProcessor",value);}
    @Override public void insertVersion(Registration value,String defaultsJson){session.insert("processorManifest.insertVersion",Map.of("registration",value,"defaultsJson",defaultsJson));}
    @Override public void insertInput(PortRegistration value){session.insert("processorManifest.insertInput",value);}
    @Override public void insertOutput(PortRegistration value){session.insert("processorManifest.insertOutput",value);}
}
