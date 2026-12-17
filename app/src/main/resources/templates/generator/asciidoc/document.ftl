= ${doc.database.name} — Schema Documentation
:toc: left
:toclevels: 3
:icons: font
:source-highlighter: highlight.js

Database: `${doc.database.address}` / `${doc.database.name}`

Captured: ${capturedAt}

<#if doc.views?has_content>
    == Views

    <#list doc.views as view>
        <#assign imgPath = imagePaths[view.name]!'' />
        <#include "view.ftl">
    </#list>
</#if>
<#if doc.nodeLabels.values()?has_content>
    == Node Labels

    <#list doc.nodeLabels.values() as label>
        <#assign viewNames = labelMembership[label.name]![] />
        <#include "label.ftl">
    </#list>
</#if>
<#if doc.relationshipTypes.values()?has_content>
    == Relationship Types

    <#list doc.relationshipTypes.values() as rel>
        <#assign viewNames = relMembership[rel.name]![] />
        <#assign displayName = relDisplayNames[rel.name]!rel.name />
        <#assign parameterised = relParameterised[rel.name]!false />
        <#include "rel.ftl">
    </#list>
</#if>
<#include "constraints.ftl">
