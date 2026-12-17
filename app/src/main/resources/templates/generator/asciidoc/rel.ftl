=== ${displayName}

${rel.statistics.count} relationships<#if viewNames?has_content> | _Appears in: ${viewNames?join(", ")}_</#if>

<#if rel.statistics.connections?has_content>
    <#list rel.statistics.connections as conn>
        * `(:<#list conn.startLabels as l>${l}<#sep> | :</#sep></#list>)-[:${rel.name}]->(:<#list conn.endLabels as l>${l}<#sep> | :</#sep></#list>)` — ${conn.count}
    </#list>

</#if>
<#if rel.annotations.dataSource?has_content && includeDataSource>
    _Source: ${rel.annotations.dataSource}_

</#if>
<#if rel.annotations.description?has_content>
    ${rel.annotations.description}

</#if>
<#if parameterised>
    <#assign shownCount = [rel.pattern.instances?size, 5]?min>
    NOTE: Parameterised type. Raw type names encode runtime metadata in the suffix. Representative names: `${rel.pattern.instances[0..<shownCount]?join("`, `")}`<#if rel.pattern.instances?size gt 5> (+${rel.pattern.instances?size - 5} more)</#if>

    [%header,cols="1,2,3,3"]
    |===
    |Slot|Name|Description|Example values

    <#list rel.pattern.parameters as param>
        |${param.position + 1}|`${param.annotations.name}`|${param.annotations.description}|`${param.exampleValues?join("`, `")}`
    </#list>
    |===

</#if>
<#if rel.properties.values()?has_content>
    [%header,cols="2,2,1,4<#if includeDataSource>,3</#if>"]
    |===
    |Property|Type(s)|Mandatory|Description<#if includeDataSource>|Data source</#if>

    <#list rel.properties.values() as p>
        |`${p.name}`|${p.statistics.types?join(", ")}|${p.statistics.nullable?then("no","yes")}|${p.annotations.description}<#if includeDataSource>|${p.annotations.dataSource!""}</#if>
    </#list>
    |===

</#if>
