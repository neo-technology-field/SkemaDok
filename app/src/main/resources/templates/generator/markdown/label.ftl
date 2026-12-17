### `${label.name}`

Role: **${label.classification.role!"ENTITY"}** — ${label.statistics.nodeCount} nodes<#if viewNames?has_content> | _Appears in: ${viewNames?join(", ")}_</#if>

<#if label.annotations.dataSource?has_content && includeDataSource>
    _Source: ${label.annotations.dataSource}_

</#if>
<#if label.annotations.description?has_content>
    ${label.annotations.description}

</#if>
<#if label.properties.values()?has_content>
    | Property | Type(s) | Mandatory | Description<#if includeDataSource> | Data source</#if> |
    |---|---|---|---<#if includeDataSource>|---</#if>|
    <#list label.properties.values() as p>
        | `${p.name}` | ${p.statistics.types?join(", ")} | ${p.statistics.nullable?then("no","yes")} | ${p.annotations.description}<#if includeDataSource> | ${p.annotations.dataSource!""}</#if> |
    </#list>

</#if>
