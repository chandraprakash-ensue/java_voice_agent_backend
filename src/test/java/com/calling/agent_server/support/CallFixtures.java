package com.calling.agent_server.support;

import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.entity.User;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.UUID;

@Transactional
public class CallFixtures {
    private final EntityManager entities;

    public CallFixtures(EntityManager entities) {
        this.entities = entities;
    }

    // Worker routes are bound at startup, so these fixture IDs must match the configured UUIDs.
    public User createOwner(UUID tenantId, String name) {
        entities.createQuery("insert into Tenant (id, businessName, status) values (:id, :name, :status)")
                .setParameter("id", tenantId).setParameter("name", name)
                .setParameter("status", TenantStatus.ACTIVE).executeUpdate();
        var owner = new User(entities.getReference(Tenant.class, tenantId), name,
                UUID.randomUUID() + "@example.test", "unused", null);
        entities.persist(owner);
        entities.flush();
        return owner;
    }

    public void createAgent(UUID id, User owner, String title) {
        entities.createQuery("""
                insert into Agent (id, tenant, title, systemPrompt, openingMessage, createdBy, status)
                values (:id, :tenant, :title, 'Test instructions', 'Hello', :owner, :status)
                """).setParameter("id", id).setParameter("tenant", owner.getTenant())
                .setParameter("title", title).setParameter("owner", owner)
                .setParameter("status", AgentStatus.PUBLISHED).executeUpdate();
    }

    public void provision(UUID id, String voice, String providerId, String worker) {
        var agent = entities.find(Agent.class, id);
        agent.setSettings(JsonNodeFactory.instance.objectNode().put("provider", "ELEVENLABS").put("voiceId", voice));
        agent.finishSync(providerId, worker);
    }

    public void removeTenants(List<UUID> ids) {
        entities.createQuery("delete from CallTurn t where t.callLog.tenant.id in :ids")
                .setParameter("ids", ids).executeUpdate();
        entities.createQuery("delete from CallLog c where c.tenant.id in :ids")
                .setParameter("ids", ids).executeUpdate();
        entities.createQuery("delete from Agent a where a.tenant.id in :ids")
                .setParameter("ids", ids).executeUpdate();
        entities.createQuery("delete from User u where u.tenant.id in :ids")
                .setParameter("ids", ids).executeUpdate();
        entities.createQuery("delete from Tenant t where t.id in :ids")
                .setParameter("ids", ids).executeUpdate();
    }
}
