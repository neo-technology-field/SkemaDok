<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>${doc.database.name?html} — Schema Documentation</title>
    <style>
        body {
            font-family: system-ui, sans-serif;
            max-width: 960px;
            margin: 0 auto;
            padding: 2rem;
            color: #1f2328;
            line-height: 1.6;
        }

        h1 {
            font-size: 1.8rem;
            border-bottom: 1px solid #d0d7de;
            padding-bottom: 0.5rem;
        }

        h2 {
            font-size: 1.4rem;
            margin-top: 2.5rem;
            border-bottom: 1px solid #d0d7de;
            padding-bottom: 0.25rem;
        }

        h3 {
            font-size: 1.1rem;
            margin-top: 1.8rem;
        }

        code {
            background: #f6f8fa;
            padding: 0.1em 0.3em;
            border-radius: 3px;
            font-family: ui-monospace, monospace;
            font-size: 0.9em;
        }

        table {
            border-collapse: collapse;
            width: 100%;
            margin: 1rem 0;
            font-size: 0.9rem;
        }

        th, td {
            border: 1px solid #d0d7de;
            padding: 6px 12px;
            text-align: left;
        }

        th {
            background: #f6f8fa;
            font-weight: 600;
        }

        tr:nth-child(even) td {
            background: #f6f8fa;
        }

        .view-img {
            max-width: 100%;
            height: auto;
            border: 1px solid #d0d7de;
            border-radius: 4px;
            margin: 1rem 0;
        }

        .meta {
            color: #57606a;
            font-size: 0.9rem;
        }

        hr {
            border: none;
            border-top: 1px solid #d0d7de;
            margin: 2rem 0;
        }
    </style>
</head>
<body>

<h1>${doc.database.name?html} — Schema Documentation</h1>
<p class="meta"><strong>Database:</strong> <code>${doc.database.address?html}</code> /
    <code>${doc.database.name?html}</code></p>
<p class="meta"><strong>Captured:</strong> ${capturedAt?html}</p>
<hr>

<#if doc.views?has_content>
    <h2>Views</h2>
    <#list doc.views as view>
        <h3>${view.name?html}</h3>
        <#if view.description?has_content>
            <p>${view.description?html}</p>
        </#if>
        <#assign imgData = imagePaths[view.name]!'' />
        <#if imgData?has_content>
            <img src="data:image/png;base64,${imgData}" alt="${view.name?html}" class="view-img">
        </#if>
    </#list>
</#if>

<#if doc.nodeLabels.values()?has_content>
    <h2>Node Labels</h2>
    <#list doc.nodeLabels.values() as label>
        <#assign viewNames = labelMembership[label.name]![] />
        <h3><code>${label.name?html}</code></h3>
        <p>Role: <strong>${(label.classification.role!"ENTITY")?html}</strong> — ${label.statistics.nodeCount} nodes<#if viewNames?has_content> |
            <em>Appears in: ${viewNames?join(", ")?html}</em></#if></p>
        <#if label.annotations.dataSource?has_content && includeDataSource>
            <p><em>Source: ${label.annotations.dataSource?html}</em></p>
        </#if>
        <#if label.annotations.description?has_content>
            <p>${label.annotations.description?html}</p>
        </#if>
        <#if label.properties.values()?has_content>
            <table>
                <thead>
                <tr>
                    <th>Property</th>
                    <th>Type(s)</th>
                    <th>Mandatory</th>
                    <th>Description</th><#if includeDataSource>
                    <th>Data source</th></#if></tr>
                </thead>
                <tbody>
                <#list label.properties.values() as p>
                    <tr>
                        <td><code>${p.name?html}</code></td>
                        <td>${p.statistics.types?join(", ")?html}</td>
                        <td>${p.statistics.nullable?then("no","yes")}</td>
                        <td>${p.annotations.description?html}</td><#if includeDataSource>
                        <td>${(p.annotations.dataSource!"")?html}</td></#if></tr>
                </#list>
                </tbody>
            </table>
        </#if>
    </#list>
</#if>

<#if doc.relationshipTypes.values()?has_content>
    <h2>Relationship Types</h2>
    <#list doc.relationshipTypes.values() as rel>
        <#assign viewNames = relMembership[rel.name]![] />
        <#assign displayName = relDisplayNames[rel.name]!rel.name />
        <#assign parameterised = relParameterised[rel.name]!false />
        <h3><code>${displayName?html}</code></h3>
        <p>${rel.statistics.count} relationships<#if viewNames?has_content> | <em>Appears
            in: ${viewNames?join(", ")?html}</em></#if></p>
        <#if rel.statistics.connections?has_content>
            <ul>
                <#list rel.statistics.connections as conn>
                    <li><code>(:<#list conn.startLabels as l>${l?html}<#sep> | :</#sep></#list>)-[:${rel.name?html}
                            ]->(:<#list conn.endLabels as l>${l?html}<#sep> | :</#sep></#list>)</code> — ${conn.count}
                    </li>
                </#list>
            </ul>
        </#if>
        <#if rel.annotations.dataSource?has_content && includeDataSource>
            <p><em>Source: ${rel.annotations.dataSource?html}</em></p>
        </#if>
        <#if rel.annotations.description?has_content>
            <p>${rel.annotations.description?html}</p>
        </#if>
        <#if parameterised>
            <#assign shownCount = [rel.pattern.instances?size, 5]?min>
            <p><em>Parameterised type. Raw type names encode runtime metadata in the suffix. Representative names:
                    <code>${rel.pattern.instances[0..<shownCount]?join("</code>, <code>")}</code><#if rel.pattern.instances?size gt 5> (+${rel.pattern.instances?size - 5} more)</#if>
                </em></p>
            <table>
                <thead>
                <tr>
                    <th>Slot</th>
                    <th>Name</th>
                    <th>Description</th>
                    <th>Example values</th>
                </tr>
                </thead>
                <tbody>
                <#list rel.pattern.parameters as param>
                    <tr>
                        <td>${param.position + 1}</td>
                        <td><code>${param.annotations.name?html}</code></td>
                        <td>${param.annotations.description?html}</td>
                        <td><code>${param.exampleValues?join("</code>, <code>")}</code></td>
                    </tr>
                </#list>
                </tbody>
            </table>
        </#if>
        <#if rel.properties.values()?has_content>
            <table>
                <thead>
                <tr>
                    <th>Property</th>
                    <th>Type(s)</th>
                    <th>Mandatory</th>
                    <th>Description</th><#if includeDataSource>
                    <th>Data source</th></#if></tr>
                </thead>
                <tbody>
                <#list rel.properties.values() as p>
                    <tr>
                        <td><code>${p.name?html}</code></td>
                        <td>${p.statistics.types?join(", ")?html}</td>
                        <td>${p.statistics.nullable?then("no","yes")}</td>
                        <td>${p.annotations.description?html}</td><#if includeDataSource>
                        <td>${(p.annotations.dataSource!"")?html}</td></#if></tr>
                </#list>
                </tbody>
            </table>
        </#if>
    </#list>
</#if>

<hr>
<h2>Indexes</h2>
<#if doc.indexes?has_content>
    <table>
        <thead>
        <tr>
            <th>Name</th>
            <th>Type</th>
            <th>Entity</th>
            <th>Labels / Types</th>
            <th>Properties</th>
            <th>Read count</th>
            <th>Options</th>
        </tr>
        </thead>
        <tbody>
        <#list doc.indexes as idx>
            <tr>
                <td><code>${idx.name?html}</code></td>
                <td>${idx.type?html}</td>
                <td>${idx.target.kind?html}</td>
                <td>${idx.target.names?join(", ")?html}</td>
                <td>${idx.properties?join(", ")?html}</td>
                <td>${idx.readCount}</td>
                <td>${(idx.indexConfig!"")?html}</td>
            </tr>
        </#list>
        </tbody>
    </table>
<#else>
    <p>No indexes collected.</p>
</#if>

<h2>Constraints</h2>
<#if doc.constraints.values()?has_content>
    <table>
        <thead>
        <tr>
            <th>Name</th>
            <th>Type</th>
            <th>Entity</th>
            <th>Labels / Types</th>
            <th>Properties</th>
        </tr>
        </thead>
        <tbody>
        <#list doc.constraints.values() as c>
            <tr>
                <td><code>${c.name?html}</code></td>
                <td>${c.type?html}</td>
                <td>${c.target.kind?html}</td>
                <td>${c.target.names?join(", ")?html}</td>
                <td>${c.properties?join(", ")?html}</td>
            </tr>
        </#list>
        </tbody>
    </table>
<#else>
    <p>No constraints collected.</p>
</#if>

</body>
</html>
